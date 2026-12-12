package com.yms.project.service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.realtime.ChatAccessLost;
import com.yms._core.response.ApiErrorResponse.FieldViolation;
import com.yms._core.security.ResourceAccessGuard;
import com.yms.chat.service.ChatReadInitialization;
import com.yms.project.dto.ProjectMemberAdded;
import com.yms.project.dto.ProjectMemberCandidate;
import com.yms.project.dto.ProjectMemberHistoryItem;
import com.yms.project.dto.ProjectMemberItem;
import com.yms.project.dto.ProjectMembersView;
import com.yms.project.entity.ProjectMember;
import com.yms.project.entity.ProjectMemberHistory;
import com.yms.project.entity.ProjectOwnerHistory;
import com.yms.project.entity.VideoProject;
import com.yms.project.repository.ProjectMemberQueries;
import com.yms.project.repository.ProjectMemberQueries.ProjectLabels;
import com.yms.workspace.entity.WorkspaceMember;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 프로젝트 참여와 소유권 변경을 제작팀·프로젝트 잠금 경계에서 검증합니다. */
@Service
public class ProjectMembershipService {
    private final EntityManager entities;
    private final ResourceAccessGuard access;
    private final ProjectMemberQueries queries;
    private final ChatReadInitialization chatReads;
    private final ProjectRoomEvents roomEvents;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    /** 프로젝트 조회, 채팅 초기화와 참여 종료 이벤트에 필요한 서비스를 받습니다. */
    public ProjectMembershipService(EntityManager entities, ResourceAccessGuard access, ProjectMemberQueries queries,
            ChatReadInitialization chatReads, ProjectRoomEvents roomEvents,
            ApplicationEventPublisher events, Clock clock) {
        this.entities = entities;
        this.access = access;
        this.queries = queries;
        this.chatReads = chatReads;
        this.roomEvents = roomEvents;
        this.events = events;
        this.clock = clock;
    }

    /** 프로젝트 개설 트랜잭션에서 생성자를 활성 EDIT 참여자로 등록합니다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void registerOwner(long projectId, long ownerWorkspaceMemberId, Instant now) {
        firstParticipation(projectId, ownerWorkspaceMemberId, "EDIT", null, now);
    }

    /** 접근 검증을 완료한 프로젝트 상세에서 활성 참여자만 조회하는 공통 진입점입니다. */
    @Transactional(readOnly = true)
    public List<ProjectMemberItem> activeMembers(long projectId) {
        VideoProject project = requireProject(projectId, LockModeType.NONE);
        return queries.members(project, true, null);
    }

    /** 활성 참여자 및 제작팀 관리자에게 필터를 적용한 참여 목록을 반환합니다. */
    @Transactional(readOnly = true)
    public ProjectMembersView list(long userId, long projectId, Boolean active, String permission) {
        Context context = visible(userId, projectId);
        return view(context, active, permission);
    }

    /** 프로젝트를 관리할 수 있는 사용자에게 활성 제작팀 후보를 반환합니다. */
    @Transactional(readOnly = true)
    public List<ProjectMemberCandidate> candidates(long userId, long projectId) {
        Context context = visible(userId, projectId);
        requireManagement(context, false);
        return queries.candidates(context.project());
    }

    /** 종료된 참여를 포함한 특정 참여자의 감사 기록을 관리자에게 반환합니다. */
    @Transactional(readOnly = true)
    public List<ProjectMemberHistoryItem> histories(long userId, long projectId, long projectMemberId) {
        Context context = visible(userId, projectId);
        requireManagement(context, true);
        ProjectMember member = entities.find(ProjectMember.class, projectMemberId);
        if (member == null || member.getProjectId() != projectId) {
            throw new ApiException(ApiErrorCode.PROJECT_MEMBER_NOT_FOUND);
        }
        return queries.histories(projectId, projectMemberId);
    }

    /** 요청한 제작팀 멤버를 모두 검증한 뒤 최초 참여 또는 재참여로 등록합니다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ProjectMemberAdded add(long userId, long projectId, List<Long> workspaceMemberIds, String permission) {
        Mutation mutation = lock(userId, projectId, workspaceMemberIds, null, false);
        Context context = mutation.context();
        Map<Long, ProjectMember> byWorkspaceMember = mutation.projectMembers().stream()
                .collect(Collectors.toMap(ProjectMember::getWorkspaceMemberId, Function.identity()));
        List<FieldViolation> invalid = workspaceMemberIds.stream().filter(memberId -> {
            WorkspaceMember candidate = mutation.workspaceMembers().get(memberId);
            ProjectMember existing = byWorkspaceMember.get(memberId);
            return candidate == null || !"ACTIVE".equals(candidate.getStatus()) || (existing != null && existing.isActive());
        }).map(memberId -> new FieldViolation("workspaceMemberIds", memberId.toString(),
                "추가할 수 없는 제작팀 멤버입니다.")).toList();
        if (!invalid.isEmpty()) {
            throw new ApiException(ApiErrorCode.PROJECT_MEMBER_STATE_CHANGED, null, invalid);
        }
        Map<Long, Long> incomplete = queries.incompleteCounts(projectId);
        Instant at = now();
        long restored = 0;
        for (Long memberId : workspaceMemberIds) {
            ProjectMember existing = byWorkspaceMember.get(memberId);
            if (existing == null) {
                firstParticipation(projectId, memberId, permission, context.actor().getWorkspaceMemberId(), at);
            } else {
                String previousPermission = existing.getPermissionLevel();
                existing.rejoin(permission, at);
                entities.persist(ProjectMemberHistory.record(existing, "REJOINED", previousPermission, false,
                        context.actor().getWorkspaceMemberId(), at));
                if ("EDIT".equals(permission)) {
                    restored += incomplete.getOrDefault(existing.getProjectMemberId(), 0L);
                }
            }
            roomEvents.stateChanged(mutation.workspaceMembers().get(memberId).getUserId(),
                    context.project().getWorkspaceId(), projectId);
        }
        requireActiveOwner(mutation);
        return new ProjectMemberAdded(view(context, null, null), restored);
    }

    /** 활성 참여자의 프로젝트 권한을 수정하고 실제 변경 이력을 저장합니다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ProjectMembersView changePermission(long userId, long projectId, long projectMemberId, String permission) {
        Mutation mutation = lock(userId, projectId, List.of(), projectMemberId, false);
        ProjectMember member = target(mutation, projectMemberId, ApiErrorCode.PROJECT_MEMBER_NOT_FOUND);
        requireActive(member, mutation);
        if (isOwner(mutation.context().project(), member) && "VIEW".equals(permission)) {
            throw new ApiException(ApiErrorCode.PROJECT_OWNER_CANNOT_BE_REMOVED);
        }
        if (!member.getPermissionLevel().equals(permission)) {
            String previousPermission = member.getPermissionLevel();
            member.changePermission(permission);
            entities.persist(ProjectMemberHistory.record(member, "PERMISSION_CHANGED", previousPermission, true,
                    mutation.context().actor().getWorkspaceMemberId(), now()));
        }
        requireActiveOwner(mutation);
        return view(mutation.context(), null, null);
    }

    /** 기존 담당 참조를 보존하면서 활성 참여와 채팅 접근을 종료합니다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ProjectMembersView remove(long userId, long projectId, long projectMemberId) {
        Mutation mutation = lock(userId, projectId, List.of(), projectMemberId, false);
        ProjectMember member = target(mutation, projectMemberId, ApiErrorCode.PROJECT_MEMBER_NOT_FOUND);
        requireActive(member, mutation);
        if (isOwner(mutation.context().project(), member)) {
            throw new ApiException(ApiErrorCode.PROJECT_OWNER_CANNOT_BE_REMOVED);
        }
        Instant at = now();
        member.endParticipation(at);
        entities.persist(ProjectMemberHistory.record(member, "LEFT", member.getPermissionLevel(), true,
                mutation.context().actor().getWorkspaceMemberId(), at));
        requireActiveOwner(mutation);
        WorkspaceMember targetWorkspaceMember = mutation.workspaceMembers().get(member.getWorkspaceMemberId());
        long targetUserId = targetWorkspaceMember.getUserId();
        roomEvents.removed(targetUserId, mutation.context().project().getWorkspaceId(), projectId);
        events.publishEvent(ChatAccessLost.projectParticipation(targetUserId, projectId));
        return view(mutation.context(), null, null);
    }

    /** 최신 버전을 기준으로 보관 여부를 유지하며 다른 활성 EDIT 참여자에게 소유권을 이전합니다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ProjectMembersView transfer(long userId, long projectId, long newOwnerMemberId, long expectedVersion) {
        Mutation mutation = lock(userId, projectId, List.of(), newOwnerMemberId, true);
        Context context = mutation.context();
        VideoProject project = context.project();
        if (project.getVersion() != expectedVersion) {
            throw new ApiException(ApiErrorCode.PROJECT_VERSION_CONFLICT);
        }
        ProjectMember next = target(mutation, newOwnerMemberId, ApiErrorCode.PROJECT_MEMBER_STATE_CHANGED);
        requireActive(next, mutation);
        if (isOwner(project, next) || !"EDIT".equals(next.getPermissionLevel())) {
            throw new ApiException(ApiErrorCode.PROJECT_MEMBER_STATE_CHANGED);
        }
        ProjectMember previous = requireActiveOwner(mutation);
        Instant at = now();
        project.transferOwner(next.getWorkspaceMemberId(), at);
        entities.persist(new ProjectOwnerHistory(projectId, previous.getProjectMemberId(), next.getProjectMemberId(),
                context.actor().getWorkspaceMemberId(), at));
        requireActiveOwner(mutation);
        entities.flush();
        return view(context, null, null);
    }

    private Context visible(long userId, long projectId) {
        access.requireProjectRead(userId, projectId);
        VideoProject project = requireProject(projectId, LockModeType.NONE);
        return new Context(project, entities.find(WorkspaceMember.class, actorId(userId, project.getWorkspaceId())));
    }

    private Mutation lock(long userId, long projectId, List<Long> workspaceMemberIds, Long targetProjectMemberId,
            boolean allowArchived) {
        access.requireProjectRead(userId, projectId);
        long workspaceId = entities.createQuery("SELECT p.workspaceId FROM VideoProject p WHERE p.projectId = :id",
                Long.class).setParameter("id", projectId).getResultList().stream().findFirst()
                .orElseThrow(ProjectMembershipService::projectNotFound);
        long actorId = actorId(userId, workspaceId);
        Set<Long> requested = new TreeSet<>(workspaceMemberIds);
        requested.add(actorId);
        if (targetProjectMemberId != null) {
            entities.createQuery("""
                    SELECT pm.workspaceMemberId FROM ProjectMember pm
                    WHERE pm.projectId = :projectId AND pm.projectMemberId = :memberId
                    """, Long.class).setParameter("projectId", projectId).setParameter("memberId", targetProjectMemberId)
                    .getResultList().forEach(requested::add);
        }
        Map<Long, WorkspaceMember> lockedWorkspace = lockWorkspaceMembers(workspaceId, requested);
        WorkspaceMember actor = lockedWorkspace.get(actorId);
        if (actor == null || actor.getUserId() != userId || !"ACTIVE".equals(actor.getStatus())
                || actor.getWorkspace().isDeleted()) {
            throw projectNotFound();
        }
        VideoProject project = requireProject(projectId, LockModeType.PESSIMISTIC_WRITE);
        List<ProjectMember> lockedProject = entities.createQuery("""
                SELECT pm.projectMemberId FROM ProjectMember pm WHERE pm.projectId = :id ORDER BY pm.projectMemberId
                """, Long.class).setParameter("id", projectId).getResultList().stream()
                .map(id -> entities.find(ProjectMember.class, id, LockModeType.PESSIMISTIC_WRITE)).toList();
        Context context = new Context(project, actor);
        if (!canManage(context)) {
            if (lockedProject.stream().noneMatch(pm -> pm.isActive() && pm.getWorkspaceMemberId() == actorId)) {
                throw new ApiException(ApiErrorCode.FORBIDDEN_PROJECT_ACCESS);
            }
            throw new ApiException(ApiErrorCode.INSUFFICIENT_PROJECT_PERMISSIONS);
        }
        requireManagement(context, allowArchived);
        return new Mutation(context, lockedWorkspace, lockedProject);
    }

    private Map<Long, WorkspaceMember> lockWorkspaceMembers(long workspaceId, Set<Long> requested) {
        return entities.createQuery("""
                SELECT m.workspaceMemberId FROM WorkspaceMember m WHERE m.workspaceId = :workspaceId
                  AND m.workspaceMemberId IN :ids ORDER BY m.workspaceMemberId
                """, Long.class).setParameter("workspaceId", workspaceId).setParameter("ids", requested)
                .getResultList().stream()
                .map(id -> entities.find(WorkspaceMember.class, id, LockModeType.PESSIMISTIC_WRITE))
                .collect(Collectors.toMap(WorkspaceMember::getWorkspaceMemberId, Function.identity()));
    }

    private long actorId(long userId, long workspaceId) {
        return entities.createQuery("""
                SELECT m.workspaceMemberId FROM WorkspaceMember m JOIN m.workspace w
                WHERE m.workspaceId = :workspaceId AND m.userId = :userId AND m.status = 'ACTIVE' AND w.isDeleted = false
                """, Long.class).setParameter("userId", userId).setParameter("workspaceId", workspaceId)
                .getResultList().stream().findFirst().orElseThrow(ProjectMembershipService::projectNotFound);
    }

    private VideoProject requireProject(long projectId, LockModeType lock) {
        VideoProject project = entities.find(VideoProject.class, projectId, lock);
        if (project == null || project.getDeletedAt() != null) {
            throw projectNotFound();
        }
        return project;
    }

    private void firstParticipation(long projectId, long memberId, String permission, Long actorMemberId, Instant at) {
        ProjectMember member = new ProjectMember(projectId, memberId, permission, at);
        entities.persist(member);
        entities.persist(ProjectMemberHistory.record(member, "JOINED", null, null, actorMemberId, at));
        chatReads.initialize(projectId, member.getProjectMemberId(), at);
    }

    private ProjectMembersView view(Context context, Boolean active, String permission) {
        VideoProject project = context.project();
        ProjectLabels labels = queries.labels(project);
        List<ProjectMemberItem> members = queries.members(project, active, permission);
        return new ProjectMembersView(project.getProjectId(), project.getTitle(), labels.channelName(),
                labels.ownerName(), project.getStatus(), project.getVersion(), project.getArchivedAt() != null,
                canManage(context), members.stream().filter(ProjectMemberItem::active).toList(),
                members.stream().filter(item -> !item.active()).toList());
    }

    private static ProjectMember target(Mutation mutation, long id, ApiErrorCode missing) {
        return mutation.projectMembers().stream().filter(member -> member.getProjectMemberId() == id).findFirst()
                .orElseThrow(() -> new ApiException(missing));
    }

    private static void requireActive(ProjectMember member, Mutation mutation) {
        WorkspaceMember workspaceMember = mutation.workspaceMembers().get(member.getWorkspaceMemberId());
        if (!member.isActive() || workspaceMember == null || !"ACTIVE".equals(workspaceMember.getStatus())) {
            throw new ApiException(ApiErrorCode.PROJECT_MEMBER_STATE_CHANGED);
        }
    }

    private static ProjectMember requireActiveOwner(Mutation mutation) {
        return mutation.projectMembers().stream().filter(member -> isOwner(mutation.context().project(), member)
                && member.isActive() && "EDIT".equals(member.getPermissionLevel())).findFirst()
                .orElseThrow(() -> new ApiException(ApiErrorCode.PROJECT_MEMBER_STATE_CHANGED));
    }

    private static boolean isOwner(VideoProject project, ProjectMember member) {
        return Objects.equals(project.getOwnerMemberId(), member.getWorkspaceMemberId());
    }

    private static void requireManagement(Context context, boolean allowArchived) {
        if (!canManage(context)) {
            throw new ApiException(ApiErrorCode.INSUFFICIENT_PROJECT_PERMISSIONS);
        }
        if (!allowArchived && context.project().getArchivedAt() != null) {
            throw new ApiException(ApiErrorCode.INVALID_RESOURCE_STATE);
        }
    }

    private static boolean canManage(Context context) {
        String role = context.actor().getWorkspaceRole();
        return "OWNER".equals(role) || "ADMIN".equals(role)
                || context.project().getOwnerMemberId().equals(context.actor().getWorkspaceMemberId());
    }

    private static ApiException projectNotFound() {
        return new ApiException(ApiErrorCode.PROJECT_NOT_FOUND);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }

    private record Context(VideoProject project, WorkspaceMember actor) {
    }

    private record Mutation(Context context, Map<Long, WorkspaceMember> workspaceMembers,
                            List<ProjectMember> projectMembers) {
    }
}
