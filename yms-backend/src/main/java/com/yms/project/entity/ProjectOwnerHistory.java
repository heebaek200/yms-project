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

/** 프로젝트 소유권 이전 이력입니다. */
@Entity
@Table(name = "project_owner_histories")
public class ProjectOwnerHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "project_owner_history_id", nullable = false)
    private Long projectOwnerHistoryId;

    @Column(name = "project_id", nullable = false)
    private Long projectId;

    @Column(name = "from_project_member_id", nullable = false)
    private Long fromProjectMemberId;

    @Column(name = "to_project_member_id", nullable = false)
    private Long toProjectMemberId;

    @Column(name = "changed_by_member_id", nullable = false)
    private Long changedByMemberId;

    @Column(name = "changed_at", nullable = false, columnDefinition = "DATETIME")
    private Instant changedAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "project_id", insertable = false, updatable = false)
    private VideoProject project;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "from_project_member_id", insertable = false, updatable = false)
    private ProjectMember fromProjectMember;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "to_project_member_id", insertable = false, updatable = false)
    private ProjectMember toProjectMember;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "changed_by_member_id", insertable = false, updatable = false)
    private WorkspaceMember changedByMember;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected ProjectOwnerHistory() {
    }

    /** 프로젝트 소유권의 이전 참여자와 새 참여자 및 행위자를 기록합니다. */
    public ProjectOwnerHistory(long projectId, long previousMemberId, long nextMemberId, long actorMemberId,
            Instant now) {
        this.projectId = projectId;
        fromProjectMemberId = previousMemberId;
        toProjectMemberId = nextMemberId;
        changedByMemberId = actorMemberId;
        changedAt = now;
    }

    /**
     * Project 소유권 이력 ID 값을 반환합니다.
     *
     * @return Project 소유권 이력 ID
     */
    public Long getProjectOwnerHistoryId() {
        return projectOwnerHistoryId;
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
     * 이전 Owner 값을 반환합니다.
     *
     * @return 이전 Owner
     */
    public Long getFromProjectMemberId() {
        return fromProjectMemberId;
    }

    /**
     * 새 Owner 값을 반환합니다.
     *
     * @return 새 Owner
     */
    public Long getToProjectMemberId() {
        return toProjectMemberId;
    }

    /**
     * 처리자 값을 반환합니다.
     *
     * @return 처리자
     */
    public Long getChangedByMemberId() {
        return changedByMemberId;
    }

    /**
     * 이전 시각 값을 반환합니다.
     *
     * @return 이전 시각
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
     * 이전 Owner 참조를 반환합니다.
     *
     * @return 이전 Owner
     */
    public ProjectMember getFromProjectMember() {
        return fromProjectMember;
    }

    /**
     * 새 Owner 참조를 반환합니다.
     *
     * @return 새 Owner
     */
    public ProjectMember getToProjectMember() {
        return toProjectMember;
    }

    /**
     * 처리자 참조를 반환합니다.
     *
     * @return 처리자
     */
    public WorkspaceMember getChangedByMember() {
        return changedByMember;
    }
}
