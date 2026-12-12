package com.yms.workspace.entity;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** 발신 계정과 수신 이메일별 초대 한도 잠금 키입니다. */
@Entity
@Table(name = "workspace_invitation_rate_locks")
public class WorkspaceInvitationRateLock {

    @EmbeddedId
    private WorkspaceInvitationRateLockId id;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected WorkspaceInvitationRateLock() {
    }

    /**
     * 행의 복합 식별자를 반환합니다.
     *
     * @return 복합 식별자
     */
    public WorkspaceInvitationRateLockId getId() {
        return id;
    }
}
