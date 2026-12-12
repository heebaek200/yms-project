package com.yms.workspace.service;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.workspace.entity.WorkspaceMember;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 하위 업무 변경 전 활성 제작팀 멤버십을 잠그고 현재 권한을 확인합니다. */
@Service
public class WorkspaceMemberAccess {
    private final EntityManager entities;

    /** 멤버십을 쓰기 트랜잭션에 묶을 영속성 컨텍스트를 받습니다. */
    public WorkspaceMemberAccess(EntityManager entities) {
        this.entities = entities;
    }

    /** 활성 멤버를 잠그고 변경의 행위자를 나타내는 멤버십 ID를 반환합니다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public long requireMemberForWrite(long userId, long workspaceId) {
        return lockMember(userId, workspaceId).getWorkspaceMemberId();
    }

    /** 활성 OWNER 또는 ADMIN을 잠그고 행위자 멤버십 ID를 반환합니다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public long requireAdminForWrite(long userId, long workspaceId) {
        return requireManager(userId, workspaceId, ApiErrorCode.FORBIDDEN_WORKSPACE_ADMIN);
    }

    /** 재무 변경자는 활성 관리자여야 하며 권한 부족 시 재무 전용 오류를 반환한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public long requireFinanceManagerForWrite(long userId, long workspaceId) {
        return requireManager(userId, workspaceId, ApiErrorCode.FORBIDDEN_FINANCE_ACCESS);
    }

    private long requireManager(long userId, long workspaceId, ApiErrorCode forbidden) {
        WorkspaceMember member = lockMember(userId, workspaceId);
        if (!"OWNER".equals(member.getWorkspaceRole()) && !"ADMIN".equals(member.getWorkspaceRole())) {
            throw new ApiException(forbidden);
        }
        return member.getWorkspaceMemberId();
    }

    private WorkspaceMember lockMember(long userId, long workspaceId) {
        WorkspaceMember member = entities.createQuery("""
                SELECT m FROM WorkspaceMember m
                WHERE m.workspaceId = :workspaceId AND m.userId = :userId AND m.status = 'ACTIVE'
                """, WorkspaceMember.class).setParameter("workspaceId", workspaceId).setParameter("userId", userId)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE).getResultList().stream().findFirst()
                .orElseThrow(() -> new ApiException(ApiErrorCode.FORBIDDEN_WORKSPACE_ACCESS));
        boolean available = !entities.createQuery("""
                SELECT w.workspaceId FROM Workspace w WHERE w.workspaceId = :workspaceId AND w.isDeleted = false
                """, Long.class).setParameter("workspaceId", workspaceId).getResultList().isEmpty();
        if (!available) {
            throw new ApiException(ApiErrorCode.FORBIDDEN_WORKSPACE_ACCESS);
        }
        return member;
    }
}
