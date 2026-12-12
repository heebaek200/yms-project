package com.yms.notification.entity;

import com.yms.project.entity.VideoProject;
import com.yms.settlement.entity.Settlement;
import com.yms.task.entity.ProjectTask;
import com.yms.user.entity.User;
import com.yms.workspace.entity.Workspace;
import com.yms.workspace.entity.WorkspaceInvitation;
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

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", insertable = false, updatable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "workspace_id", insertable = false, updatable = false)
    private Workspace workspace;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "actor_user_id", insertable = false, updatable = false)
    private User actorUser;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "project_id", insertable = false, updatable = false)
    private VideoProject project;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "project_task_id", insertable = false, updatable = false)
    private ProjectTask projectTask;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "workspace_invitation_id", insertable = false, updatable = false)
    private WorkspaceInvitation workspaceInvitation;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "settlement_id", insertable = false, updatable = false)
    private Settlement settlement;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected Notification() {
    }

    private Notification(long userId, Long workspaceId, String notificationType, Long actorUserId, Long projectId,
            Long projectTaskId, Long settlementId, Long workspaceInvitationId, String messageSummary, Instant createdAt) {
        this.userId = userId;
        this.workspaceId = workspaceId;
        this.notificationType = notificationType;
        this.actorUserId = actorUserId;
        this.projectId = projectId;
        this.projectTaskId = projectTaskId;
        this.settlementId = settlementId;
        this.workspaceInvitationId = workspaceInvitationId;
        this.messageSummary = messageSummary;
        this.createdAt = createdAt;
    }

    /** 기존 사용자에게 발송한 제작팀 초대의 알림을 만듭니다. */
    public static Notification workspaceInvitation(long userId, long workspaceId, long invitationId,
            long actorUserId, String message, Instant now) {
        return new Notification(userId, workspaceId, "WORKSPACE_INVITATION", actorUserId, null, null, null,
                invitationId, message, now);
    }

    /** Task 작업 변경이나 배정 상태를 알려 줄 알림을 만든다. */
    public static Notification taskUpdate(long userId, long workspaceId, long projectId, long taskId,
            long actorUserId, String message, Instant now) {
        return new Notification(userId, workspaceId, "TASK_UPDATE", actorUserId, projectId, taskId, null, null,
                message, now);
    }

    /** 프로젝트 채팅을 받는 사용자에게 전달할 알림을 만든다. */
    public static Notification chatMessage(long userId, long workspaceId, long projectId,
            long actorUserId, String message, Instant now) {
        return new Notification(userId, workspaceId, "NEW_CHAT", actorUserId, projectId, null, null, null, message, now);
    }

    /** 정산 상태 변경을 지급 대상자에게 전달할 알림을 만든다. */
    public static Notification settlementUpdate(long userId, long workspaceId, long settlementId,
            long actorUserId, String message, Instant now) {
        return new Notification(userId, workspaceId, "SETTLEMENT_UPDATE", actorUserId, null, null, settlementId, null,
                message, now);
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

    /**
     * 수신 사용자 참조를 반환합니다.
     *
     * @return 수신 사용자
     */
    public User getUser() {
        return user;
    }

    /**
     * 관련 Workspace 참조를 반환합니다.
     *
     * @return 관련 Workspace 또는 연결되지 않은 경우 null
     */
    public Workspace getWorkspace() {
        return workspace;
    }

    /**
     * 알림을 발생시킨 사용자 참조를 반환합니다.
     *
     * @return 알림을 발생시킨 사용자 또는 연결되지 않은 경우 null
     */
    public User getActorUser() {
        return actorUser;
    }

    /**
     * 관련 Project 참조를 반환합니다.
     *
     * @return 관련 Project 또는 연결되지 않은 경우 null
     */
    public VideoProject getProject() {
        return project;
    }

    /**
     * 관련 Task 참조를 반환합니다.
     *
     * @return 관련 Task 또는 연결되지 않은 경우 null
     */
    public ProjectTask getProjectTask() {
        return projectTask;
    }

    /**
     * 관련 초대 참조를 반환합니다.
     *
     * @return 관련 초대 또는 연결되지 않은 경우 null
     */
    public WorkspaceInvitation getWorkspaceInvitation() {
        return workspaceInvitation;
    }

    /**
     * 관련 Settlement 참조를 반환합니다.
     *
     * @return 관련 Settlement 또는 연결되지 않은 경우 null
     */
    public Settlement getSettlement() {
        return settlement;
    }
}
