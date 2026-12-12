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

/** 프로젝트의 참여자와 편집 권한입니다. */
@Entity
@Table(name = "project_members")
public class ProjectMember {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "project_member_id", nullable = false)
    private Long projectMemberId;

    @Column(name = "project_id", nullable = false)
    private Long projectId;

    @Column(name = "workspace_member_id", nullable = false)
    private Long workspaceMemberId;

    @Column(name = "permission_level", nullable = false, length = 10)
    private String permissionLevel;

    @Column(name = "is_active", nullable = false)
    private boolean isActive;

    @Column(name = "joined_at", nullable = false, columnDefinition = "DATETIME")
    private Instant joinedAt;

    @Column(name = "left_at", columnDefinition = "DATETIME")
    private Instant leftAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "project_id", insertable = false, updatable = false)
    private VideoProject project;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "workspace_member_id", insertable = false, updatable = false)
    private WorkspaceMember workspaceMember;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected ProjectMember() {
    }

    /** 제작팀의 활성 멤버를 프로젝트 참여자로 등록합니다. */
    public ProjectMember(long projectId, long workspaceMemberId, String permission, Instant now) {
        this.projectId = projectId;
        this.workspaceMemberId = workspaceMemberId;
        rejoin(permission, now);
    }

    /** 종료된 기존 참여 행을 새 참여 시각과 지정 권한으로 되살립니다. */
    public void rejoin(String permission, Instant now) {
        permissionLevel = permission;
        isActive = true;
        joinedAt = now;
        leftAt = null;
    }

    /** 활성 참여자의 프로젝트 권한을 지정합니다. */
    public void changePermission(String permission) {
        permissionLevel = permission;
    }

    /** 기존 담당자 및 참여 이력의 참조를 유지하고 참여 자격만 종료합니다. */
    public void endParticipation(Instant now) {
        isActive = false;
        leftAt = now;
    }

    /**
     * Project 참여자 ID 값을 반환합니다.
     *
     * @return Project 참여자 ID
     */
    public Long getProjectMemberId() {
        return projectMemberId;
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
     * Workspace 멤버 값을 반환합니다.
     *
     * @return Workspace 멤버
     */
    public Long getWorkspaceMemberId() {
        return workspaceMemberId;
    }

    /**
     * EDIT / VIEW 값을 반환합니다.
     *
     * @return EDIT / VIEW
     */
    public String getPermissionLevel() {
        return permissionLevel;
    }

    /**
     * 현재 Project 참여 여부 값을 반환합니다.
     *
     * @return 현재 Project 참여 여부
     */
    public boolean isActive() {
        return isActive;
    }

    /**
     * Project 참여 시각 값을 반환합니다.
     *
     * @return Project 참여 시각
     */
    public Instant getJoinedAt() {
        return joinedAt;
    }

    /**
     * Project 제외 시각 값을 반환합니다.
     *
     * @return Project 제외 시각
     */
    public Instant getLeftAt() {
        return leftAt;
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
     * Workspace 멤버 참조를 반환합니다.
     *
     * @return Workspace 멤버
     */
    public WorkspaceMember getWorkspaceMember() {
        return workspaceMember;
    }
}
