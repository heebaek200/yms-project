package com.yms.settlement.service;

import java.util.TreeSet;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.workspace.entity.WorkspaceMember;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Component;

/** 관리자와 현재 작업자 경계를 확인하며 작업 후보와 공통으로 잠그는 행을 관리한다. */
@Component
class SettlementAccess {
    private final EntityManager entities;

    SettlementAccess(EntityManager entities) {
        this.entities = entities;
    }

    long admin(long workspaceId, long userId) {
        Identity actor = activeIdentity(workspaceId, userId);
        if (!isAdmin(actor.role())) {
            throw financeForbidden();
        }
        return actor.memberId();
    }

    long worker(long workspaceId, long userId) {
        Identity actor = activeIdentity(workspaceId, userId);
        if (!"MEMBER".equals(actor.role())) {
            throw financeForbidden();
        }
        return actor.memberId();
    }

    Locked lock(long workspaceId, long userId, long workerMemberId) {
        long actorId = admin(workspaceId, userId);
        boolean existingWorker = !entities.createQuery("""
                SELECT worker.workspaceMemberId FROM WorkspaceMember worker
                WHERE worker.workspaceMemberId = :workerId AND worker.workspaceId = :workspaceId
                """, Long.class).setParameter("workerId", workerMemberId).setParameter("workspaceId", workspaceId)
                .getResultList().isEmpty();
        if (!existingWorker) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        // 작업 수정과 같은 작업자 행을 잠근다. 후보가 비어 있어도 잠금은 유지한다.
        TreeSet<Long> ids = new TreeSet<>();
        ids.add(actorId);
        ids.add(workerMemberId);
        for (Long memberId : ids) {
            entities.find(WorkspaceMember.class, memberId, LockModeType.PESSIMISTIC_WRITE);
        }
        WorkspaceMember actor = entities.find(WorkspaceMember.class, actorId);
        WorkspaceMember worker = entities.find(WorkspaceMember.class, workerMemberId);
        if (actor == null || !"ACTIVE".equals(actor.getStatus()) || actor.getWorkspace().isDeleted()) {
            throw accessForbidden();
        }
        if (!isAdmin(actor.getWorkspaceRole())) {
            throw financeForbidden();
        }
        if (worker == null || worker.getWorkspaceId() != workspaceId) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        return new Locked(actor, worker);
    }

    private Identity activeIdentity(long workspaceId, long userId) {
        Object[] result = entities.createQuery("""
                SELECT membership.workspaceMemberId, membership.workspaceRole
                FROM WorkspaceMember membership JOIN membership.workspace workspace
                WHERE membership.workspaceId = :workspaceId AND membership.userId = :userId
                  AND membership.status = 'ACTIVE' AND workspace.isDeleted = FALSE
                """, Object[].class).setParameter("workspaceId", workspaceId).setParameter("userId", userId)
                .getResultList().stream().findFirst().orElseThrow(SettlementAccess::accessForbidden);
        return new Identity((Long) result[0], (String) result[1]);
    }

    private static boolean isAdmin(String role) {
        return "OWNER".equals(role) || "ADMIN".equals(role);
    }

    private static ApiException financeForbidden() {
        return new ApiException(ApiErrorCode.FORBIDDEN_FINANCE_ACCESS);
    }

    private static ApiException accessForbidden() {
        return new ApiException(ApiErrorCode.FORBIDDEN_WORKSPACE_ACCESS);
    }

    private record Identity(long memberId, String role) {
    }

    record Locked(WorkspaceMember actor, WorkspaceMember worker) {
    }
}
