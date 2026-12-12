package com.yms.workspace.entity;

import com.yms.user.entity.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;

/** 제작팀의 조직 멤버입니다. */
@Entity
@Table(name = "workspace_members")
public class WorkspaceMember {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "workspace_member_id", nullable = false)
    private Long workspaceMemberId;

    @Column(name = "workspace_id", nullable = false)
    private Long workspaceId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "workspace_role", nullable = false, length = 20)
    private String workspaceRole;

    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @Column(name = "joined_at", nullable = false, columnDefinition = "DATETIME")
    private Instant joinedAt;

    @Column(name = "left_at", columnDefinition = "DATETIME")
    private Instant leftAt;

    @Column(name = "created_by")
    private Long createdBy;

    @Column(name = "created_at", nullable = false, columnDefinition = "DATETIME")
    private Instant createdAt;

    @Column(name = "updated_by")
    private Long updatedBy;

    @Column(name = "updated_at", columnDefinition = "DATETIME")
    private Instant updatedAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "workspace_id", insertable = false, updatable = false)
    private Workspace workspace;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", insertable = false, updatable = false)
    private User user;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected WorkspaceMember() {
    }

    /** 제작팀에 처음 참여하는 활성 멤버십을 작성합니다. */
    public WorkspaceMember(long workspaceId, long userId, String workspaceRole, long actorUserId, Instant now) {
        this.workspaceId = workspaceId;
        this.userId = userId;
        this.workspaceRole = workspaceRole;
        status = "ACTIVE";
        joinedAt = now;
        createdBy = actorUserId;
        createdAt = now;
    }

    /** 재초대 수락 시 기존 조직 이력을 유지하며 일반 멤버로 복귀합니다. */
    public void restore(long actorUserId, Instant now) {
        workspaceRole = "MEMBER";
        status = "ACTIVE";
        leftAt = null;
        recordUpdate(actorUserId, now);
    }

    /** 활성 멤버의 조직 권한을 변경합니다. */
    public void changeRole(String nextRole, long actorUserId, Instant now) {
        workspaceRole = nextRole;
        recordUpdate(actorUserId, now);
    }

    /** 본인 탈퇴와 관리자의 제외 상태를 구분하고 접근 종료 시각을 남깁니다. */
    public void depart(boolean voluntary, long actorUserId, Instant now) {
        status = voluntary ? "LEFT" : "REMOVED";
        leftAt = now;
        recordUpdate(actorUserId, now);
    }

    private void recordUpdate(long actorUserId, Instant now) {
        updatedBy = actorUserId;
        updatedAt = now;
    }

    /**
     * Workspace 멤버 ID 값을 반환합니다.
     *
     * @return Workspace 멤버 ID
     */
    public Long getWorkspaceMemberId() {
        return workspaceMemberId;
    }

    /**
     * Workspace 값을 반환합니다.
     *
     * @return Workspace
     */
    public Long getWorkspaceId() {
        return workspaceId;
    }

    /**
     * 사용자 값을 반환합니다.
     *
     * @return 사용자
     */
    public Long getUserId() {
        return userId;
    }

    /**
     * OWNER / ADMIN / MEMBER 값을 반환합니다.
     *
     * @return OWNER / ADMIN / MEMBER
     */
    public String getWorkspaceRole() {
        return workspaceRole;
    }

    /**
     * ACTIVE / LEFT / REMOVED 값을 반환합니다.
     *
     * @return ACTIVE / LEFT / REMOVED
     */
    public String getStatus() {
        return status;
    }

    /**
     * 참여 시각 값을 반환합니다.
     *
     * @return 참여 시각
     */
    public Instant getJoinedAt() {
        return joinedAt;
    }

    /**
     * 탈퇴 / 제외 시각 값을 반환합니다.
     *
     * @return 탈퇴 / 제외 시각
     */
    public Instant getLeftAt() {
        return leftAt;
    }

    /**
     * 등록 사용자 값을 반환합니다.
     *
     * @return 등록 사용자
     */
    public Long getCreatedBy() {
        return createdBy;
    }

    /**
     * 등록 시각 값을 반환합니다.
     *
     * @return 등록 시각
     */
    public Instant getCreatedAt() {
        return createdAt;
    }

    /**
     * 수정 사용자 값을 반환합니다.
     *
     * @return 수정 사용자
     */
    public Long getUpdatedBy() {
        return updatedBy;
    }

    /**
     * 수정 시각 값을 반환합니다.
     *
     * @return 수정 시각
     */
    public Instant getUpdatedAt() {
        return updatedAt;
    }

    /**
     * Workspace 참조를 반환합니다.
     *
     * @return Workspace
     */
    public Workspace getWorkspace() {
        return workspace;
    }

    /**
     * 사용자 참조를 반환합니다.
     *
     * @return 사용자
     */
    public User getUser() {
        return user;
    }
}
