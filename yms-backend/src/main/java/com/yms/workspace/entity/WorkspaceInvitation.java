package com.yms.workspace.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** 제작팀의 이메일 초대입니다. */
@Entity
@Table(name = "workspace_invitations")
public class WorkspaceInvitation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "workspace_invitation_id", nullable = false)
    private Long workspaceInvitationId;

    @Column(name = "workspace_id", nullable = false)
    private Long workspaceId;

    @Column(name = "email", nullable = false, length = 255)
    private String email;

    @Column(name = "invited_user_id")
    private Long invitedUserId;

    @Column(name = "invited_by_member_id", nullable = false)
    private Long invitedByMemberId;

    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @Column(name = "sent_at", nullable = false, columnDefinition = "DATETIME")
    private Instant sentAt;

    @Column(name = "expires_at", columnDefinition = "DATETIME")
    private Instant expiresAt;

    @Column(name = "responded_at", columnDefinition = "DATETIME")
    private Instant respondedAt;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected WorkspaceInvitation() {
    }

    /**
     * 초대 ID 값을 반환합니다.
     *
     * @return 초대 ID
     */
    public Long getWorkspaceInvitationId() {
        return workspaceInvitationId;
    }

    /**
     * 초대 대상 Workspace 값을 반환합니다.
     *
     * @return 초대 대상 Workspace
     */
    public Long getWorkspaceId() {
        return workspaceId;
    }

    /**
     * 정규화한 초대 이메일 값을 반환합니다.
     *
     * @return 정규화한 초대 이메일
     */
    public String getEmail() {
        return email;
    }

    /**
     * 이미 가입된 사용자 또는 가입 후 연결된 사용자 값을 반환합니다.
     *
     * @return 이미 가입된 사용자 또는 가입 후 연결된 사용자
     */
    public Long getInvitedUserId() {
        return invitedUserId;
    }

    /**
     * 초대한 OWNER / ADMIN 값을 반환합니다.
     *
     * @return 초대한 OWNER / ADMIN
     */
    public Long getInvitedByMemberId() {
        return invitedByMemberId;
    }

    /**
     * PENDING / ACCEPTED / REJECTED / CANCELLED 값을 반환합니다.
     *
     * @return PENDING / ACCEPTED / REJECTED / CANCELLED
     */
    public String getStatus() {
        return status;
    }

    /**
     * 초대 생성 시각 값을 반환합니다.
     *
     * @return 초대 생성 시각
     */
    public Instant getSentAt() {
        return sentAt;
    }

    /**
     * 초대 만료 시각 값을 반환합니다.
     *
     * @return 초대 만료 시각
     */
    public Instant getExpiresAt() {
        return expiresAt;
    }

    /**
     * 수락 / 거절 시각 값을 반환합니다.
     *
     * @return 수락 / 거절 시각
     */
    public Instant getRespondedAt() {
        return respondedAt;
    }
}
