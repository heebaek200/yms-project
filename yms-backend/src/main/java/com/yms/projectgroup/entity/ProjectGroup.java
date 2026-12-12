package com.yms.projectgroup.entity;

import com.yms.workspace.entity.Workspace;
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
import java.time.LocalDate;

/** 프로젝트를 묶는 프로젝트 그룹입니다. */
@Entity
@Table(name = "project_groups")
public class ProjectGroup {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "project_group_id", nullable = false)
    private Long projectGroupId;

    @Column(name = "workspace_id", nullable = false)
    private Long workspaceId;

    @Column(name = "name", nullable = false, length = 150)
    private String name;

    @Column(name = "description", columnDefinition = "TEXT")
    private String description;

    @Column(name = "start_date")
    private LocalDate startDate;

    @Column(name = "end_date")
    private LocalDate endDate;

    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @Column(name = "created_by_member_id", nullable = false)
    private Long createdByMemberId;

    @Column(name = "created_at", nullable = false, columnDefinition = "DATETIME")
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "workspace_id", insertable = false, updatable = false)
    private Workspace workspace;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by_member_id", insertable = false, updatable = false)
    private WorkspaceMember createdByMember;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected ProjectGroup() {
    }

    /** 제작팀의 새 그룹을 준비 상태로 등록합니다. */
    public ProjectGroup(long workspaceId, String name, String description, LocalDate startDate, LocalDate endDate,
            long createdByMemberId, Instant createdAt) {
        this.workspaceId = workspaceId;
        this.name = name;
        this.description = description;
        this.startDate = startDate;
        this.endDate = endDate;
        this.status = "PLANNING";
        this.createdByMemberId = createdByMemberId;
        this.createdAt = createdAt;
    }

    /** 기존값과 입력을 합쳐 검증한 그룹 설정을 반영합니다. */
    public void edit(String name, String description, LocalDate startDate, LocalDate endDate, String status) {
        this.name = name;
        this.description = description;
        this.startDate = startDate;
        this.endDate = endDate;
        this.status = status;
    }

    /**
     * ProjectGroup ID 값을 반환합니다.
     *
     * @return ProjectGroup ID
     */
    public Long getProjectGroupId() {
        return projectGroupId;
    }

    /**
     * 소속 Workspace 값을 반환합니다.
     *
     * @return 소속 Workspace
     */
    public Long getWorkspaceId() {
        return workspaceId;
    }

    /**
     * 프로젝트 그룹명 값을 반환합니다.
     *
     * @return 프로젝트 그룹명
     */
    public String getName() {
        return name;
    }

    /**
     * 설명 값을 반환합니다.
     *
     * @return 설명
     */
    public String getDescription() {
        return description;
    }

    /**
     * 시작일 값을 반환합니다.
     *
     * @return 시작일
     */
    public LocalDate getStartDate() {
        return startDate;
    }

    /**
     * 종료일 값을 반환합니다.
     *
     * @return 종료일
     */
    public LocalDate getEndDate() {
        return endDate;
    }

    /**
     * PLANNING / ACTIVE / COMPLETED / CANCELLED 값을 반환합니다.
     *
     * @return PLANNING / ACTIVE / COMPLETED / CANCELLED
     */
    public String getStatus() {
        return status;
    }

    /**
     * 프로젝트 그룹 생성자 값을 반환합니다.
     *
     * @return 프로젝트 그룹 생성자
     */
    public Long getCreatedByMemberId() {
        return createdByMemberId;
    }

    /**
     * 프로젝트 그룹 생성 시각 값을 반환합니다.
     *
     * @return 프로젝트 그룹 생성 시각
     */
    public Instant getCreatedAt() {
        return createdAt;
    }

    /**
     * 소속 Workspace 참조를 반환합니다.
     *
     * @return 소속 Workspace
     */
    public Workspace getWorkspace() {
        return workspace;
    }

    /**
     * 프로젝트 그룹 생성자 참조를 반환합니다.
     *
     * @return 프로젝트 그룹 생성자
     */
    public WorkspaceMember getCreatedByMember() {
        return createdByMember;
    }
}
