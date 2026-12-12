package com.yms.notification.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** 사용자에게 전달된 알림입니다. */
@Entity
@Table(name = "notifications")
public class Notification {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "notification_id", nullable = false)
    private Long notificationId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "workspace_id")
    private Long workspaceId;

    @Column(name = "notification_type", nullable = false, length = 40)
    private String notificationType;

    @Column(name = "actor_user_id")
    private Long actorUserId;

    @Column(name = "project_id")
    private Long projectId;

    @Column(name = "project_task_id")
    private Long projectTaskId;

    @Column(name = "settlement_id")
    private Long settlementId;

    @Column(name = "workspace_invitation_id")
    private Long workspaceInvitationId;

    @Column(name = "message_summary", nullable = false, length = 500)
    private String messageSummary;

    @Column(name = "created_at", nullable = false, columnDefinition = "DATETIME")
    private Instant createdAt;

    @Column(name = "read_at", columnDefinition = "DATETIME")
    private Instant readAt;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected Notification() {
    }

    /**
     * 알림 ID 값을 반환합니다.
     *
     * @return 알림 ID
     */
    public Long getNotificationId() {
        return notificationId;
    }

    /**
     * 수신 사용자 값을 반환합니다.
     *
     * @return 수신 사용자
     */
    public Long getUserId() {
        return userId;
    }

    /**
     * 관련 Workspace 값을 반환합니다.
     *
     * @return 관련 Workspace
     */
    public Long getWorkspaceId() {
        return workspaceId;
    }

    /**
     * TASK_UPDATE / NEW_CHAT / WORKSPACE_INVITATION / SETTLEMENT_UPDATE 등 값을 반환합니다.
     *
     * @return TASK_UPDATE / NEW_CHAT / WORKSPACE_INVITATION / SETTLEMENT_UPDATE 등
     */
    public String getNotificationType() {
        return notificationType;
    }

    /**
     * 알림을 발생시킨 사용자 값을 반환합니다.
     *
     * @return 알림을 발생시킨 사용자
     */
    public Long getActorUserId() {
        return actorUserId;
    }

    /**
     * 관련 Project 값을 반환합니다.
     *
     * @return 관련 Project
     */
    public Long getProjectId() {
        return projectId;
    }

    /**
     * 관련 Task 값을 반환합니다.
     *
     * @return 관련 Task
     */
    public Long getProjectTaskId() {
        return projectTaskId;
    }

    /**
     * 관련 Settlement 값을 반환합니다.
     *
     * @return 관련 Settlement
     */
    public Long getSettlementId() {
        return settlementId;
    }

    /**
     * 관련 초대 값을 반환합니다.
     *
     * @return 관련 초대
     */
    public Long getWorkspaceInvitationId() {
        return workspaceInvitationId;
    }

    /**
     * 화면 표시 요약 값을 반환합니다.
     *
     * @return 화면 표시 요약
     */
    public String getMessageSummary() {
        return messageSummary;
    }

    /**
     * 알림 발생 시각 값을 반환합니다.
     *
     * @return 알림 발생 시각
     */
    public Instant getCreatedAt() {
        return createdAt;
    }

    /**
     * 읽음 시각 값을 반환합니다.
     *
     * @return 읽음 시각
     */
    public Instant getReadAt() {
        return readAt;
    }
}
