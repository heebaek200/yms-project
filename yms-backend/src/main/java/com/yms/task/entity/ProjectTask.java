package com.yms.task.entity;

import com.yms.project.entity.ProjectMember;
import com.yms.project.entity.VideoProject;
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
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/** 프로젝트에서 수행할 세부 작업입니다. */
@Entity
@Table(name = "project_tasks")
public class ProjectTask {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "project_task_id", nullable = false)
    private Long projectTaskId;

    @Column(name = "project_id", nullable = false)
    private Long projectId;

    @Column(name = "task_type_id", nullable = false)
    private Long taskTypeId;

    @Column(name = "content", length = 150)
    private String content;

    @Column(name = "assignee_project_member_id", nullable = false)
    private Long assigneeProjectMemberId;

    @Column(name = "start_date")
    private LocalDate startDate;

    @Column(name = "end_date")
    private LocalDate endDate;

    @Column(name = "worker_amount", nullable = false, precision = 15, scale = 2)
    private BigDecimal workerAmount;

    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @Column(name = "completed_at", columnDefinition = "DATETIME")
    private Instant completedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "created_by_member_id", nullable = false)
    private Long createdByMemberId;

    @Column(name = "created_at", nullable = false, columnDefinition = "DATETIME")
    private Instant createdAt;

    @Column(name = "updated_by_member_id")
    private Long updatedByMemberId;

    @Column(name = "updated_at", columnDefinition = "DATETIME")
    private Instant updatedAt;

    @Column(name = "deleted_by_member_id")
    private Long deletedByMemberId;

    @Column(name = "deleted_at", columnDefinition = "DATETIME")
    private Instant deletedAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "project_id", insertable = false, updatable = false)
    private VideoProject project;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "task_type_id", insertable = false, updatable = false)
    private TaskType taskType;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "assignee_project_member_id", insertable = false, updatable = false)
    private ProjectMember assigneeProjectMember;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by_member_id", insertable = false, updatable = false)
    private WorkspaceMember createdByMember;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "updated_by_member_id", insertable = false, updatable = false)
    private WorkspaceMember updatedByMember;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "deleted_by_member_id", insertable = false, updatable = false)
    private WorkspaceMember deletedByMember;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected ProjectTask() {
    }

    /**
     * Task ID 값을 반환합니다.
     *
     * @return Task ID
     */
    public Long getProjectTaskId() {
        return projectTaskId;
    }

    /**
     * Project 값을 반환합니다.
     *
     * @return Project
     */
    public Long getProjectId() {
        return projectId;
    }

    /**
     * 작업 종류 값을 반환합니다.
     *
     * @return 작업 종류
     */
    public Long getTaskTypeId() {
        return taskTypeId;
    }

    /**
     * 사용자 표시용 작업 내용 값을 반환합니다.
     *
     * @return 사용자 표시용 작업 내용
     */
    public String getContent() {
        return content;
    }

    /**
     * 담당 Project Member 값을 반환합니다.
     *
     * @return 담당 Project Member
     */
    public Long getAssigneeProjectMemberId() {
        return assigneeProjectMemberId;
    }

    /**
     * 작업 시작일 값을 반환합니다.
     *
     * @return 작업 시작일
     */
    public LocalDate getStartDate() {
        return startDate;
    }

    /**
     * 작업 종료일 값을 반환합니다.
     *
     * @return 작업 종료일
     */
    public LocalDate getEndDate() {
        return endDate;
    }

    /**
     * 작업자 지급 예정 금액 값을 반환합니다.
     *
     * @return 작업자 지급 예정 금액
     */
    public BigDecimal getWorkerAmount() {
        return workerAmount;
    }

    /**
     * WAITING / PROGRESS / REVIEW / COMPLETED 값을 반환합니다.
     *
     * @return WAITING / PROGRESS / REVIEW / COMPLETED
     */
    public String getStatus() {
        return status;
    }

    /**
     * 완료 시각 값을 반환합니다.
     *
     * @return 완료 시각
     */
    public Instant getCompletedAt() {
        return completedAt;
    }

    /**
     * 낙관적 잠금 버전 값을 반환합니다.
     *
     * @return 낙관적 잠금 버전
     */
    public Long getVersion() {
        return version;
    }

    /**
     * 생성 사용자 값을 반환합니다.
     *
     * @return 생성 사용자
     */
    public Long getCreatedByMemberId() {
        return createdByMemberId;
    }

    /**
     * 생성 시각 값을 반환합니다.
     *
     * @return 생성 시각
     */
    public Instant getCreatedAt() {
        return createdAt;
    }

    /**
     * 최종 수정 사용자 값을 반환합니다.
     *
     * @return 최종 수정 사용자
     */
    public Long getUpdatedByMemberId() {
        return updatedByMemberId;
    }

    /**
     * 최종 수정 시각 값을 반환합니다.
     *
     * @return 최종 수정 시각
     */
    public Instant getUpdatedAt() {
        return updatedAt;
    }

    /**
     * 논리 삭제 사용자 값을 반환합니다.
     *
     * @return 논리 삭제 사용자
     */
    public Long getDeletedByMemberId() {
        return deletedByMemberId;
    }

    /**
     * 논리 삭제 시각 값을 반환합니다.
     *
     * @return 논리 삭제 시각
     */
    public Instant getDeletedAt() {
        return deletedAt;
    }

    /**
     * Project 참조를 반환합니다.
     *
     * @return Project
     */
    public VideoProject getProject() {
        return project;
    }

    /**
     * 작업 종류 참조를 반환합니다.
     *
     * @return 작업 종류
     */
    public TaskType getTaskType() {
        return taskType;
    }

    /**
     * 담당 Project Member 참조를 반환합니다.
     *
     * @return 담당 Project Member
     */
    public ProjectMember getAssigneeProjectMember() {
        return assigneeProjectMember;
    }

    /**
     * 생성 사용자 참조를 반환합니다.
     *
     * @return 생성 사용자
     */
    public WorkspaceMember getCreatedByMember() {
        return createdByMember;
    }

    /**
     * 최종 수정 사용자 참조를 반환합니다.
     *
     * @return 최종 수정 사용자 또는 연결되지 않은 경우 null
     */
    public WorkspaceMember getUpdatedByMember() {
        return updatedByMember;
    }

    /**
     * 논리 삭제 사용자 참조를 반환합니다.
     *
     * @return 논리 삭제 사용자 또는 연결되지 않은 경우 null
     */
    public WorkspaceMember getDeletedByMember() {
        return deletedByMember;
    }
}
