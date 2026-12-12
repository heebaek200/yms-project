package com.yms.project.service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.realtime.ChatAccessLost;
import com.yms._core.security.ResourceAccessGuard;
import com.yms.channel.service.ProjectChannelAccess;
import com.yms.project.dto.ProjectRequests;
import com.yms.project.dto.ProjectRequests.Create;
import com.yms.project.dto.ProjectRequests.Delete;
import com.yms.project.dto.ProjectRequests.Update;
import com.yms.project.dto.ProjectViews.Deleted;
import com.yms.project.dto.ProjectViews.Detail;
import com.yms.project.entity.ProjectStatusHistory;
import com.yms.project.entity.VideoProject;
import com.yms.project.entity.VideoProject.Details;
import com.yms.projectgroup.service.ProjectGroupAccess;
import com.yms.video.service.VideoContentProjectDeletion;
import com.yms.workspace.service.WorkspaceMemberAccess;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 프로젝트 쓰기를 권한, 버전, 타입과 연결의 무결성 규칙에 맞춰 적용합니다. */
@Service
public class ProjectCommandService {
    private static final Set<String> ARCHIVABLE = Set.of("UPLOADED", "CANCELLED");
    private final EntityManager entities;
    private final WorkspaceMemberAccess workspaceMembers;
    private final ResourceAccessGuard access;
    private final ProjectMembershipService members;
    private final ProjectGroupAccess groups;
    private final ProjectChannelAccess channels;
    private final ProjectReadService views;
    private final VideoContentProjectDeletion deletion;
    private final ProjectRoomEvents rooms;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    /** 프로젝트 변경은 도메인별 접근·이력·응답 서비스를 활용합니다. */
    public ProjectCommandService(EntityManager entities, WorkspaceMemberAccess workspaceMembers,
            ResourceAccessGuard access, ProjectMembershipService members, ProjectGroupAccess groups,
            ProjectChannelAccess channels, ProjectReadService views, VideoContentProjectDeletion deletion,
            ProjectRoomEvents rooms, ApplicationEventPublisher events, Clock clock) {
        this.entities = entities;
        this.workspaceMembers = workspaceMembers;
        this.access = access;
        this.members = members;
        this.groups = groups;
        this.channels = channels;
        this.views = views;
        this.deletion = deletion;
        this.rooms = rooms;
        this.events = events;
        this.clock = clock;
    }

    /** 최초 소유자·EDIT 참여와 상태 기록을 같은 트랜잭션에서 생성합니다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Detail create(long userId, long workspaceId, Create request) {
        long actor = workspaceMembers.requireMemberForWrite(userId, workspaceId);
        boolean manager = manager(access.requireWorkspaceMembership(userId, workspaceId));
        Details wanted = request.details();
        Long groupId = manager ? wanted.projectGroupId() : null;
        validateOpenGroup(groupId == null ? null : lockGroup(workspaceId, groupId));
        if (!channels.lockActive(workspaceId, wanted.channelId())) {
            throw invalid();
        }
        Details stored = new Details(wanted.title(), wanted.content(), wanted.channelId(), groupId, wanted.videoType(),
                wanted.status(), wanted.dueDate(), wanted.plannedUploadDate());
        Instant now = now();
        VideoProject project = new VideoProject(workspaceId, actor, stored, now);
        entities.persist(project);
        members.registerOwner(project.getProjectId(), actor, now);
        entities.persist(new ProjectStatusHistory(project.getProjectId(), null, wanted.status(), actor, now));
        entities.flush();
        return views.response(userId, project);
    }

    /** 잠긴 현재 프로젝트에 부분 변경을 적용하고 상태가 실제로 달라지면 이력을 남깁니다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Detail update(long userId, long projectId, Update request) {
        Actor actor = actor(userId, projectId);
        if (request.projectGroupId() != null && !actor.manager()) {
            throw denied();
        }
        requireEditBeforeReadingReferences(userId, projectId, actor);
        long expectedVersion = ProjectRequests.version(request.expectedVersion());
        // 그룹과 채널의 상태 변경과 충돌하지 않게 소속 리소스 행을 프로젝트보다 먼저 잠근다.
        Long requestedGroup = request.requestedGroup();
        String groupStatus = requestedGroup == null ? null : lockGroup(actor.workspaceId(), requestedGroup);
        Long channel = request.requestedChannel();
        boolean activeChannel = channel == null || channels.lockActive(actor.workspaceId(), channel);
        VideoProject project = lockProject(projectId);
        if (!canEdit(project, actor)) {
            throw denied();
        }
        requireVersion(project, expectedVersion);
        Details previous = project.details();
        Details wanted = request.apply(previous);
        if (!Objects.equals(previous.projectGroupId(), wanted.projectGroupId())) {
            validateOpenGroup(groupStatus);
        }
        if (!Objects.equals(previous.channelId(), wanted.channelId()) && !activeChannel) {
            throw invalid();
        }
        Instant archivedAt = project.getArchivedAt();
        Instant now = now();
        project.updateDetails(wanted, now);
        if (!previous.status().equals(wanted.status())) {
            entities.persist(new ProjectStatusHistory(projectId, previous.status(), wanted.status(), actor.memberId(), now));
        }
        if (!previous.title().equals(project.getTitle()) || !Objects.equals(archivedAt, project.getArchivedAt())) {
            announceState(project);
        }
        entities.flush();
        return views.response(userId, project);
    }

    /** 버전이 일치하는 프로젝트의 보관 상태만 변경합니다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Detail archive(long userId, long projectId, long expectedVersion, boolean archive) {
        Actor actor = actor(userId, projectId);
        VideoProject project = lockProject(projectId);
        requireOwnerOrManager(project, actor);
        requireVersion(project, expectedVersion);
        if (archive && !ARCHIVABLE.contains(project.getStatus())) {
            throw new ApiException(ApiErrorCode.PROJECT_STATUS_NOT_ARCHIVABLE);
        }
        if (archive != (project.getArchivedAt() != null)) {
            project.setArchived(archive, actor.memberId(), now());
            announceState(project);
        }
        entities.flush();
        return views.response(userId, project);
    }

    /** 연관 콘텐츠의 새 대표와 이력을 저장한 뒤 프로젝트를 논리 삭제합니다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Deleted delete(long userId, long projectId, Delete request) {
        Actor actor = actor(userId, projectId);
        Map<Long, Long> targets = request.assignments();
        Set<Long> ordered = new TreeSet<>(deletion.connectedProjects(projectId));
        ordered.addAll(targets.values());
        ordered.add(projectId);
        Map<Long, VideoProject> locks = new HashMap<>();
        entities.createQuery("""
                SELECT p FROM VideoProject p WHERE p.workspaceId = :workspaceId AND p.projectId IN :ids ORDER BY p.projectId
                """, VideoProject.class).setParameter("workspaceId", actor.workspaceId()).setParameter("ids", ordered)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE).getResultList().forEach(p -> locks.put(p.getProjectId(), p));
        VideoProject project = requirePresent(locks.get(projectId));
        requireOwnerOrManager(project, actor);
        requireVersion(project, ProjectRequests.version(request.expectedVersion()));
        Instant now = now();
        deletion.reassign(project, locks, targets, actor.memberId(), actor.manager(), now);
        project.markDeleted(actor.memberId(), now);
        events.publishEvent(ChatAccessLost.projectDeleted(projectId));
        audience(projectId).forEach(participant -> rooms.removed(participant, actor.workspaceId(), projectId));
        return new Deleted(projectId);
    }

    private Actor actor(long userId, long projectId) {
        long workspaceId = entities.createQuery("""
                SELECT p.workspaceId FROM VideoProject p WHERE p.projectId = :projectId AND p.deletedAt IS NULL
                """, Long.class).setParameter("projectId", projectId).getResultList().stream().findFirst()
                .orElseThrow(() -> new ApiException(ApiErrorCode.PROJECT_NOT_FOUND));
        try {
            long memberId = workspaceMembers.requireMemberForWrite(userId, workspaceId);
            return new Actor(workspaceId, memberId, manager(access.requireWorkspaceMembership(userId, workspaceId)));
        } catch (ApiException failure) {
            if (failure.code() == ApiErrorCode.FORBIDDEN_WORKSPACE_ACCESS) {
                throw new ApiException(ApiErrorCode.PROJECT_NOT_FOUND);
            }
            throw failure;
        }
    }

    private String lockGroup(long workspaceId, long groupId) {
        try {
            return groups.lockForWrite(workspaceId, groupId);
        } catch (ApiException failure) {
            if (failure.code() == ApiErrorCode.PROJECT_GROUP_NOT_FOUND) {
                throw new ApiException(ApiErrorCode.PROJECT_GROUP_NOT_IN_WORKSPACE);
            }
            throw failure;
        }
    }

    private static void validateOpenGroup(String groupStatus) {
        if ("COMPLETED".equals(groupStatus) || "CANCELLED".equals(groupStatus)) {
            throw new ApiException(ApiErrorCode.PROJECT_GROUP_CLOSED);
        }
    }

    private VideoProject lockProject(long id) {
        return requirePresent(entities.find(VideoProject.class, id, LockModeType.PESSIMISTIC_WRITE));
    }

    private static VideoProject requirePresent(VideoProject project) {
        if (project == null || project.getDeletedAt() != null) {
            throw new ApiException(ApiErrorCode.PROJECT_NOT_FOUND);
        }
        return project;
    }

    private boolean canEdit(VideoProject project, Actor actor) {
        return actor.manager() || project.getOwnerMemberId() == actor.memberId() || !entities.createQuery("""
                SELECT pm.projectMemberId FROM ProjectMember pm WHERE pm.projectId = :id
                    AND pm.workspaceMemberId = :actor AND pm.isActive = true AND pm.permissionLevel = 'EDIT'
                """, Long.class).setParameter("id", project.getProjectId()).setParameter("actor", actor.memberId())
                .setMaxResults(1).getResultList().isEmpty();
    }

    private void requireEditBeforeReadingReferences(long userId, long projectId, Actor actor) {
        if (actor.manager()) {
            return;
        }
        try {
            access.requireProjectEdit(userId, projectId);
        } catch (ApiException failure) {
            if (failure.code() == ApiErrorCode.FORBIDDEN_PROJECT_ACCESS) {
                throw denied();
            }
            throw failure;
        }
    }

    private static void requireOwnerOrManager(VideoProject project, Actor actor) {
        if (!actor.manager() && project.getOwnerMemberId() != actor.memberId()) {
            throw denied();
        }
    }

    private static void requireVersion(VideoProject project, long expectedVersion) {
        if (project.getVersion() != expectedVersion) {
            throw new ApiException(ApiErrorCode.PROJECT_VERSION_CONFLICT);
        }
    }

    private void announceState(VideoProject project) {
        audience(project.getProjectId()).forEach(recipient -> rooms.stateChanged(recipient, project.getWorkspaceId(), project.getProjectId()));
    }

    private List<Long> audience(long projectId) {
        return entities.createQuery("""
                SELECT wm.userId FROM ProjectMember pm JOIN pm.workspaceMember wm
                WHERE pm.projectId = :projectId AND pm.isActive = true AND wm.status = 'ACTIVE'
                """, Long.class).setParameter("projectId", projectId).getResultList();
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }

    private static boolean manager(String role) {
        return "OWNER".equals(role) || "ADMIN".equals(role);
    }

    private static ApiException denied() {
        return new ApiException(ApiErrorCode.INSUFFICIENT_PROJECT_PERMISSIONS);
    }

    private static ApiException invalid() {
        return new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
    }

    private record Actor(long workspaceId, long memberId, boolean manager) {
    }
}
