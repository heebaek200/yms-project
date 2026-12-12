package com.yms.project.entity;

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

/** 프로젝트의 상태 전이 이력입니다. */
@Entity
@Table(name = "project_status_histories")
public class ProjectStatusHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "project_status_history_id", nullable = false)
    private Long projectStatusHistoryId;

    @Column(name = "project_id", nullable = false)
    private Long projectId;

    @Column(name = "from_status", length = 20)
    private String fromStatus;

    @Column(name = "to_status", nullable = false, length = 20)
    private String toStatus;

    @Column(name = "changed_by_member_id", nullable = false)
    private Long changedByMemberId;

    @Column(name = "changed_at", nullable = false, columnDefinition = "DATETIME")
    private Instant changedAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "project_id", insertable = false, updatable = false)
    private VideoProject project;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "changed_by_member_id", insertable = false, updatable = false)
    private WorkspaceMember changedByMember;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected ProjectStatusHistory() {
    }

    /** 프로젝트 생성 또는 제작 상태 전이를 변경자와 함께 기록합니다. */
    public ProjectStatusHistory(long projectId, String fromStatus, String toStatus, long actorMemberId, Instant now) {
        this.projectId = projectId;
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
        this.changedByMemberId = actorMemberId;
        this.changedAt = now;
    }

    /**
     * 상태 변경 이력 ID 값을 반환합니다.
     *
     * @return 상태 변경 이력 ID
     */
    public Long getProjectStatusHistoryId() {
        return projectStatusHistoryId;
    }

    /**
     * 대상 Project 값을 반환합니다.
     *
     * @return 대상 Project
     */
    public Long getProjectId() {
        return projectId;
    }

    /**
     * 생성 전에는 NULL 값을 반환합니다.
     *
     * @return 생성 전에는 NULL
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
     * 변경 사용자 값을 반환합니다.
     *
     * @return 변경 사용자
     */
    public Long getChangedByMemberId() {
        return changedByMemberId;
    }

    /**
     * 변경 시각 값을 반환합니다.
     *
     * @return 변경 시각
     */
    public Instant getChangedAt() {
        return changedAt;
    }

    /**
     * 대상 Project 참조를 반환합니다.
     *
     * @return 대상 Project
     */
    public VideoProject getProject() {
        return project;
    }

    /**
     * 변경 사용자 참조를 반환합니다.
     *
     * @return 변경 사용자
     */
    public WorkspaceMember getChangedByMember() {
        return changedByMember;
    }
}
