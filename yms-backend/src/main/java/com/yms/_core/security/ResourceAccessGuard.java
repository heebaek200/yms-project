package com.yms._core.security;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 활성 제작팀 멤버와 프로젝트 참여 여부를 공통 업무 접근 검사에 사용한다. */
@Service
public class ResourceAccessGuard {
    private final EntityManager entityManager;

    /** 접근 검사의 조회에 현재 트랜잭션의 영속성 컨텍스트를 사용한다. */
    public ResourceAccessGuard(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** 삭제되지 않은 제작팀의 활성 멤버만 허용하고 제작팀 역할을 반환한다. */
    @Transactional(readOnly = true)
    public String requireWorkspaceMembership(long userId, long workspaceId) {
        return activeWorkspaceRole(userId, workspaceId, ApiErrorCode.FORBIDDEN_WORKSPACE_ACCESS);
    }

    /** 제작팀 관리 작업에는 활성 OWNER 또는 ADMIN 역할을 요구한다. */
    @Transactional(readOnly = true)
    public void requireWorkspaceAdmin(long userId, long workspaceId) {
        String role = activeWorkspaceRole(userId, workspaceId, ApiErrorCode.FORBIDDEN_WORKSPACE_ACCESS);
        if (!managesWorkspace(role)) {
            throw new ApiException(ApiErrorCode.FORBIDDEN_WORKSPACE_ADMIN);
        }
    }

    /** 상세 조회에서 제작팀 밖의 프로젝트를 감추고, 제작팀 관리 권한 또는 참여 자격을 확인한다. */
    @Transactional(readOnly = true)
    public void requireProjectRead(long userId, long projectId) {
        projectAccess(userId, projectId);
    }

    /** 기본 프로젝트 정보는 제작팀 관리자나 활성 EDIT 참여자만 수정하도록 검사한다. */
    @Transactional(readOnly = true)
    public void requireProjectEdit(long userId, long projectId) {
        ProjectAccess access = projectAccess(userId, projectId);
        if (!managesWorkspace(access.workspaceRole()) && !"EDIT".equals(access.projectPermission())) {
            throw new ApiException(ApiErrorCode.INSUFFICIENT_PROJECT_PERMISSIONS);
        }
    }

    private ProjectAccess projectAccess(long userId, long projectId) {
        Long workspaceId = entityManager.createQuery("""
                select p.workspaceId from VideoProject p where p.projectId = :projectId and p.deletedAt is null
                """, Long.class).setParameter("projectId", projectId).getResultList().stream().findFirst()
                .orElseThrow(() -> new ApiException(ApiErrorCode.PROJECT_NOT_FOUND));
        String role = activeWorkspaceRole(userId, workspaceId, ApiErrorCode.PROJECT_NOT_FOUND);
        if (managesWorkspace(role)) {
            return new ProjectAccess(role, null);
        }
        String permission = entityManager.createQuery("""
                select pm.permissionLevel from ProjectMember pm, WorkspaceMember m
                where pm.projectId = :projectId and pm.isActive = true
                and pm.workspaceMemberId = m.workspaceMemberId and m.workspaceId = :workspaceId
                and m.userId = :userId and m.status = 'ACTIVE'
                """, String.class).setParameter("projectId", projectId).setParameter("workspaceId", workspaceId)
                .setParameter("userId", userId).getResultList().stream().findFirst().orElse(null);
        if (permission == null) {
            throw new ApiException(ApiErrorCode.FORBIDDEN_PROJECT_ACCESS);
        }
        return new ProjectAccess(role, permission);
    }

    /** 관리 역할로 우회할 수 없는 채팅방 참여 권한을 확인하고 소속 제작팀 ID를 반환한다. */
    @Transactional(readOnly = true)
    public long requireChatParticipation(long userId, long projectId) {
        Long workspaceId = activeChatProject(userId, projectId);
        if (workspaceId == null) {
            throw new ApiException(ApiErrorCode.FORBIDDEN_CHAT_ACCESS);
        }
        return workspaceId;
    }

    /** 기존 구독의 방 제거 이벤트에 사용할 제작팀·프로젝트 참여 이력을 확인한다. */
    @Transactional(readOnly = true)
    public boolean participatedInChat(long userId, long workspaceId, long projectId) {
        return !entityManager.createQuery("""
                select pm.projectMemberId from VideoProject p, WorkspaceMember m, ProjectMember pm
                where p.projectId = :projectId and p.workspaceId = :workspaceId
                and m.workspaceId = :workspaceId and m.userId = :userId
                and pm.projectId = p.projectId and pm.workspaceMemberId = m.workspaceMemberId
                """, Long.class).setParameter("projectId", projectId).setParameter("workspaceId", workspaceId)
                .setParameter("userId", userId).setMaxResults(1).getResultList().isEmpty();
    }

    private String activeWorkspaceRole(long userId, long workspaceId, ApiErrorCode forbidden) {
        return entityManager.createQuery("""
                select m.workspaceRole from WorkspaceMember m, Workspace w
                where m.workspaceId = w.workspaceId and w.workspaceId = :workspaceId and w.isDeleted = false
                and m.userId = :userId and m.status = 'ACTIVE'
                """, String.class).setParameter("workspaceId", workspaceId).setParameter("userId", userId)
                .getResultList().stream().findFirst().orElseThrow(() -> new ApiException(forbidden));
    }

    private Long activeChatProject(long userId, long projectId) {
        return entityManager.createQuery("""
                select p.workspaceId from VideoProject p, Workspace w, WorkspaceMember m, ProjectMember pm
                where p.projectId = :projectId and p.deletedAt is null
                and p.workspaceId = w.workspaceId and w.isDeleted = false
                and m.workspaceId = w.workspaceId and m.userId = :userId and m.status = 'ACTIVE'
                and pm.projectId = p.projectId and pm.workspaceMemberId = m.workspaceMemberId and pm.isActive = true
                and pm.permissionLevel in ('EDIT', 'VIEW')
                """, Long.class).setParameter("projectId", projectId).setParameter("userId", userId)
                .getResultList().stream().findFirst().orElse(null);
    }

    private static boolean managesWorkspace(String role) {
        return "OWNER".equals(role) || "ADMIN".equals(role);
    }

    private record ProjectAccess(String workspaceRole, String projectPermission) {
    }
}
