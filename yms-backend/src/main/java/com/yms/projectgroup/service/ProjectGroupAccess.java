package com.yms.projectgroup.service;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.projectgroup.entity.ProjectGroup;
import com.yms.workspace.entity.Workspace;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 프로젝트 연결 트랜잭션의 대상 그룹을 잠그고 상태를 확인합니다. */
@Service
public class ProjectGroupAccess {
    private final EntityManager entities;

    /** 그룹 범위와 상태를 확인할 영속성 컨텍스트를 받습니다. */
    public ProjectGroupAccess(EntityManager entities) {
        this.entities = entities;
    }

    /** 제작팀 안에서만 대상 그룹을 잠그고 저장된 상태를 반환합니다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String lockForWrite(long workspaceId, long groupId) {
        return group(workspaceId, groupId, LockModeType.PESSIMISTIC_WRITE).getStatus();
    }

    /** 그룹을 잠그고 새 프로젝트 연결이 가능한 상태인지 확인합니다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireOpenForWrite(long workspaceId, long groupId) {
        requireOpen(lockForWrite(workspaceId, groupId));
    }

    ProjectGroup group(long workspaceId, long groupId, LockModeType lock) {
        if (lock == LockModeType.PESSIMISTIC_WRITE) {
            // 그룹 이름 변경의 제작팀 잠금과 신규 프로젝트 FK의 잠금 순서를 맞춥니다.
            entities.find(Workspace.class, workspaceId, LockModeType.PESSIMISTIC_READ);
        }
        return entities.createQuery("""
                SELECT g FROM ProjectGroup g
                WHERE g.workspaceId = :workspace AND g.projectGroupId = :group
                """, ProjectGroup.class).setParameter("workspace", workspaceId).setParameter("group", groupId)
                .setLockMode(lock).getResultList().stream().findFirst()
                .orElseThrow(() -> new ApiException(ApiErrorCode.PROJECT_GROUP_NOT_FOUND));
    }

    static void requireOpen(String status) {
        if ("COMPLETED".equals(status) || "CANCELLED".equals(status)) {
            throw new ApiException(ApiErrorCode.PROJECT_GROUP_CLOSED);
        }
    }
}
