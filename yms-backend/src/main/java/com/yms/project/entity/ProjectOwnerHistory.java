package com.yms.project.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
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

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected ProjectOwnerHistory() {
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
}
