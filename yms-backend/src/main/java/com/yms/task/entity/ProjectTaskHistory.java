package com.yms.task.entity;

import com.yms.workspace.entity.WorkspaceMember;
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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 세부 작업의 업무상 변경 이력입니다. */
@Entity
@Table(name = "project_task_histories")
public class ProjectTaskHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "project_task_history_id", nullable = false)
    private Long projectTaskHistoryId;

    @Column(name = "project_task_id", nullable = false)
    private Long projectTaskId;

    @Column(name = "event_type", nullable = false, length = 30)
    private String eventType;

    @Column(name = "from_status", length = 20)
    private String fromStatus;

    @Column(name = "to_status", length = 20)
    private String toStatus;

    @Column(name = "rejection_reason", length = 500)
    private String rejectionReason;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "changed_fields")
    private String changedFields;

    @Column(name = "processed_by_member_id", nullable = false)
    private Long processedByMemberId;

    @Column(name = "processed_at", nullable = false, columnDefinition = "DATETIME")
    private Instant processedAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "project_task_id", insertable = false, updatable = false)
    private ProjectTask projectTask;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "processed_by_member_id", insertable = false, updatable = false)
    private WorkspaceMember processedByMember;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected ProjectTaskHistory() {
    }

    /** Task의 변경과 같은 트랜잭션에 저장할 업무 이력을 만든다. */
    public ProjectTaskHistory(long taskId, String eventType, String fromStatus, String toStatus,
            String rejectionReason, String changedFields, long actorId, Instant now) {
        projectTaskId = taskId;
        this.eventType = eventType;
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
        this.rejectionReason = rejectionReason;
        this.changedFields = changedFields;
        processedByMemberId = actorId;
        processedAt = now;
    }

    /**
     * 작업 이력 ID 값을 반환합니다.
     *
     * @return 작업 이력 ID
     */
    public Long getProjectTaskHistoryId() {
        return projectTaskHistoryId;
    }

    /**
     * 대상 작업 값을 반환합니다.
     *
     * @return 대상 작업
     */
    public Long getProjectTaskId() {
        return projectTaskId;
    }

    /**
     * CREATED / UPDATED / STATUS_CHANGED / REJECTED / DELETED / RESTORED 값을 반환합니다.
     *
     * @return CREATED / UPDATED / STATUS_CHANGED / REJECTED / DELETED / RESTORED
     */
    public String getEventType() {
        return eventType;
    }

    /**
     * 변경 전 상태 값을 반환합니다.
     *
     * @return 변경 전 상태
     */
    public String getFromStatus() {
        return fromStatus;
    }

    /**
     * 변경 후 상태 값을 반환합니다.
     *
     * @return 변경 후 상태
     */
    public String getToStatus() {
        return toStatus;
    }

    /**
     * 반려 사유 값을 반환합니다.
     *
     * @return 반려 사유
     */
    public String getRejectionReason() {
        return rejectionReason;
    }

    /**
     * 일반 수정의 변경 필드와 이전·변경 값 값을 반환합니다.
     *
     * @return 일반 수정의 변경 필드와 이전·변경 값
     */
    public String getChangedFields() {
        return changedFields;
    }

    /**
     * 처리 사용자 값을 반환합니다.
     *
     * @return 처리 사용자
     */
    public Long getProcessedByMemberId() {
        return processedByMemberId;
    }

    /**
     * 처리 시각 값을 반환합니다.
     *
     * @return 처리 시각
     */
    public Instant getProcessedAt() {
        return processedAt;
    }

    /**
     * 대상 작업 참조를 반환합니다.
     *
     * @return 대상 작업
     */
    public ProjectTask getProjectTask() {
        return projectTask;
    }

    /**
     * 처리 사용자 참조를 반환합니다.
     *
     * @return 처리 사용자
     */
    public WorkspaceMember getProcessedByMember() {
        return processedByMember;
    }
}
