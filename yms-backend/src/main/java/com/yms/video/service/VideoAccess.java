package com.yms.video.service;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.project.entity.VideoProject;
import com.yms.video.entity.VideoContent;
import com.yms.workspace.entity.WorkspaceMember;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Service;

/** 결과물과 게시물이 연결 프로젝트의 조회·수정 권한을 공유하도록 검사합니다. */
@Service
public class VideoAccess {
    private final EntityManager entities;

    /** 현재 트랜잭션의 행 잠금과 권한 조회에 사용할 영속성 컨텍스트입니다. */
    public VideoAccess(EntityManager entities) {
        this.entities = entities;
    }

    /** 사용자에게 보이는 프로젝트를 가져오며 다른 제작팀과 비참여 프로젝트를 모두 숨깁니다. */
    public VideoProject project(long userId, long projectId) {
        VideoProject project = entities.find(VideoProject.class, projectId);
        if (project == null || project.getDeletedAt() != null) {
            throw new ApiException(ApiErrorCode.PROJECT_NOT_FOUND);
        }
        Actor actor = requireActor(userId, project.getWorkspaceId(), ApiErrorCode.PROJECT_NOT_FOUND);
        if (!readable(actor, project)) {
            throw new ApiException(ApiErrorCode.PROJECT_NOT_FOUND);
        }
        return project;
    }

    /** 현재 접근 권한이 있는 결과물과 연결 목록을 반환합니다. */
    public Scope read(long userId, long contentId, ApiErrorCode missing) {
        VideoContent content = entities.find(VideoContent.class, contentId);
        if (content == null || content.getDeletedAt() != null) {
            throw new ApiException(missing);
        }
        Actor actor = requireActor(userId, content.getWorkspaceId(), missing);
        Set<Long> connected = links(contentId);
        Scope scope = new Scope(actor, content, projects(connected, content.getWorkspaceId(), false), connected);
        requireReadable(scope, missing);
        return scope;
    }

    /** 멤버십과 프로젝트 사이에 채널을 잠글 수 있으며, 부족 권한 오류를 생략하면 호출자가 검사합니다. */
    public Scope lock(long userId, long contentId, Long targetProjectId, Runnable prepare,
            ApiErrorCode missing, ApiErrorCode insufficient) {
        Long workspaceId = workspaceId(contentId);
        if (workspaceId == null) {
            throw new ApiException(missing);
        }
        Actor actor = lockActors(List.of(userId), workspaceId).get(userId);
        if (actor == null) {
            throw new ApiException(missing);
        }
        Set<Long> priorLinks = links(contentId);
        Scope before = new Scope(actor, null, projects(priorLinks, workspaceId, false), priorLinks);
        requireReadable(before, missing);
        if (insufficient != null && !canManage(before)) {
            throw new ApiException(insufficient);
        }
        prepare.run();
        Locked locked = lockContent(contentId, workspaceId, targetProjectId, missing);
        Scope scope = new Scope(actor, locked.content(), locked.projects(), locked.connected());
        requireReadable(scope, missing);
        if (insufficient != null && !canManage(scope)) {
            throw new ApiException(insufficient);
        }
        return scope;
    }

    /** 상대의 역할을 바꾸는 작업과 직렬화하도록 요청에 참여한 활성 멤버를 ID 순으로 잠급니다. */
    public Map<Long, Actor> lockActors(Collection<Long> userIds, long workspaceId) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        List<WorkspaceMember> members = entities.createQuery("""
                SELECT m FROM WorkspaceMember m
                WHERE m.workspaceId = :workspaceId AND m.userId IN :userIds AND m.status = 'ACTIVE'
                  AND EXISTS (SELECT w.workspaceId FROM Workspace w WHERE w.workspaceId = :workspaceId AND w.isDeleted = false)
                ORDER BY m.workspaceMemberId
                """, WorkspaceMember.class).setParameter("workspaceId", workspaceId).setParameter("userIds", userIds)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE).getResultList();
        return members.stream().collect(Collectors.toMap(WorkspaceMember::getUserId, VideoAccess::actor));
    }

    /** 링크의 모든 프로젝트 행을 오름차순으로 잠근 뒤 상위 결과물 행을 잠급니다. */
    public Locked lockContent(long contentId, long workspaceId, Long targetProjectId, ApiErrorCode missing) {
        Set<Long> projectIds = links(contentId);
        if (targetProjectId != null) {
            projectIds.add(targetProjectId);
        }
        Map<Long, VideoProject> projects = projects(projectIds, workspaceId, true);
        VideoContent content = entities.find(VideoContent.class, contentId, LockModeType.PESSIMISTIC_WRITE);
        if (content == null || content.getWorkspaceId() != workspaceId || content.getDeletedAt() != null) {
            throw new ApiException(missing);
        }
        entities.refresh(content, LockModeType.PESSIMISTIC_WRITE);
        if (content.getDeletedAt() != null) {
            throw new ApiException(missing);
        }
        Set<Long> currentLinks = links(contentId);
        if (!projectIds.containsAll(currentLinks)) {
            throw new ApiException(ApiErrorCode.VIDEO_CONTENT_VERSION_CONFLICT);
        }
        return new Locked(content, projects, currentLinks);
    }

    /** 생성 직전에 프로젝트의 제작팀과 최신 삭제 상태를 잠그고 검사합니다. */
    public VideoProject lockProject(long projectId, long workspaceId) {
        VideoProject project = projects(List.of(projectId), workspaceId, true).get(projectId);
        if (project == null || project.getDeletedAt() != null) {
            throw new ApiException(ApiErrorCode.PROJECT_NOT_FOUND);
        }
        return project;
    }

    /** 아직 보이는 연결 중 하나 이상의 미보관 프로젝트에서 수정 권한이 있는지 확인합니다. */
    public boolean canManage(Scope scope) {
        return scope.connected().stream().map(scope.projects()::get)
                .anyMatch(project -> project != null && project.getArchivedAt() == null && manages(scope.actor(), project));
    }

    /** 작업 대상이 존재하고 연결 관계·권한과 독립적으로 현재 사용자에게 보이는지 확인합니다. */
    public VideoProject requireTarget(Scope scope, long projectId) {
        VideoProject project = scope.projects().get(projectId);
        if (project == null || !readable(scope.actor(), project)) {
            throw new ApiException(ApiErrorCode.PROJECT_NOT_FOUND);
        }
        return project;
    }

    /** 조회가 허용되는지와 별개로 사용자가 해당 프로젝트를 변경할 수 있는지 확인합니다. */
    public boolean manages(Actor actor, VideoProject project) {
        return project.getDeletedAt() == null && (actor.manager() || project.getOwnerMemberId() == actor.memberId()
                || permission(actor, project).contains("EDIT"));
    }

    /** 보관 상태를 제외하고는 관리 권한과 무관하게 연결 표시가 가능한지 확인합니다. */
    public boolean readable(Actor actor, VideoProject project) {
        return project.getDeletedAt() == null && (actor.manager() || project.getOwnerMemberId() == actor.memberId()
                || !permission(actor, project).isEmpty());
    }

    private void requireReadable(Scope scope, ApiErrorCode missing) {
        if (scope.connected().stream().map(scope.projects()::get)
                .noneMatch(project -> project != null && readable(scope.actor(), project))) {
            throw new ApiException(missing);
        }
    }

    private Set<Long> links(long contentId) {
        return new TreeSet<>(entities.createQuery("""
                SELECT link.id.projectId FROM ProjectVideoContent link WHERE link.id.videoContentId = :id
                """, Long.class).setParameter("id", contentId).getResultList());
    }

    /** 콘텐츠의 잠금 범위를 정하기 위해 삭제되지 않은 행의 제작팀을 가져옵니다. */
    public Long workspaceId(long contentId) {
        return entities.createQuery("""
                SELECT v.workspaceId FROM VideoContent v WHERE v.videoContentId = :id AND v.deletedAt IS NULL
                """, Long.class).setParameter("id", contentId).getResultStream().findFirst().orElse(null);
    }

    private Map<Long, VideoProject> projects(Collection<Long> ids, long workspaceId, boolean lock) {
        Map<Long, VideoProject> result = new LinkedHashMap<>();
        for (long id : new TreeSet<>(ids)) {
            VideoProject project = lock ? entities.createQuery("""
                    SELECT p FROM VideoProject p WHERE p.workspaceId = :workspace AND p.projectId = :id
                    """, VideoProject.class).setParameter("workspace", workspaceId).setParameter("id", id)
                    .setLockMode(LockModeType.PESSIMISTIC_WRITE).getResultList().stream().findFirst().orElse(null)
                    : entities.find(VideoProject.class, id);
            if (project != null && project.getWorkspaceId() == workspaceId) {
                if (lock) {
                    // 선행 조회로 같은 Project가 이미 관리 중이어도 현재 DB 값을 검증합니다.
                    entities.refresh(project, LockModeType.PESSIMISTIC_WRITE);
                }
                result.put(id, project);
            }
        }
        return result;
    }

    /** 현재 활성 제작팀 멤버의 권한을 조회하며 범위를 벗어나면 호출자가 지정한 오류를 반환합니다. */
    public Actor requireActor(long userId, long workspaceId, ApiErrorCode missing) {
        return entities.createQuery("""
                SELECT m.workspaceMemberId, m.workspaceRole FROM WorkspaceMember m
                WHERE m.workspaceId = :workspaceId AND m.userId = :userId AND m.status = 'ACTIVE'
                  AND EXISTS (SELECT w.workspaceId FROM Workspace w WHERE w.workspaceId = :workspaceId AND w.isDeleted = false)
                """, Object[].class).setParameter("workspaceId", workspaceId).setParameter("userId", userId)
                .getResultStream().map(row -> new Actor((Long) row[0], (String) row[1]))
                .findFirst().orElseThrow(() -> new ApiException(missing));
    }

    private static Actor actor(WorkspaceMember member) {
        return new Actor(member.getWorkspaceMemberId(), member.getWorkspaceRole());
    }

    private List<String> permission(Actor actor, VideoProject project) {
        return entities.createQuery("""
                SELECT pm.permissionLevel FROM ProjectMember pm WHERE pm.projectId = :projectId
                AND pm.workspaceMemberId = :memberId AND pm.isActive = true
                """, String.class).setParameter("projectId", project.getProjectId()).setParameter("memberId", actor.memberId())
                .getResultList();
    }

    /** 활성 Workspace 멤버의 개인 식별자와 현재 역할입니다. */
    public record Actor(long memberId, String role) {
        /** 프로젝트의 참여 권한과 무관하게 관리할 수 있는 제작팀 역할인지 확인합니다. */
        public boolean manager() {
            return "OWNER".equals(role) || "ADMIN".equals(role);
        }
    }

    /** 사용자에게 적용할 하나의 콘텐츠와 연결 프로젝트의 잠금된 버전입니다. */
    public record Scope(Actor actor, VideoContent content, Map<Long, VideoProject> projects, Set<Long> connected) {
    }

    /** 요청자가 여러 명일 때 공통으로 사용하는 잠금된 콘텐츠 범위입니다. */
    public record Locked(VideoContent content, Map<Long, VideoProject> projects, Set<Long> connected) {
        /** 한 요청자의 역할을 공통 잠금 범위에 적용합니다. */
        public Scope forActor(Actor actor) {
            return new Scope(actor, content, projects, connected);
        }
    }
}
