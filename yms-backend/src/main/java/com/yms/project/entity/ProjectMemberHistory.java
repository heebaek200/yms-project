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

/** 프로젝트 참여와 권한 변경 이력입니다. */
@Entity
@Table(name = "project_member_histories")
public class ProjectMemberHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "project_member_history_id", nullable = false)
    private Long projectMemberHistoryId;

    @Column(name = "project_member_id", nullable = false)
    private Long projectMemberId;

    @Column(name = "event_type", nullable = false, length = 30)
    private String eventType;

    @Column(name = "from_permission_level", length = 10)
    private String fromPermissionLevel;

    @Column(name = "to_permission_level", length = 10)
    private String toPermissionLevel;

    @Column(name = "from_is_active")
    private Boolean fromIsActive;

    @Column(name = "to_is_active", nullable = false)
    private boolean toIsActive;

    @Column(name = "change_source", nullable = false, length = 30)
    private String changeSource;

    @Column(name = "changed_by_member_id")
    private Long changedByMemberId;

    @Column(name = "changed_at", nullable = false, columnDefinition = "DATETIME")
    private Instant changedAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "project_member_id", insertable = false, updatable = false)
    private ProjectMember projectMember;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "changed_by_member_id", insertable = false, updatable = false)
    private WorkspaceMember changedByMember;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected ProjectMemberHistory() {
    }

    /** 멤버의 제작팀 접근 종료에 따른 프로젝트 참여 종료 이력을 작성합니다. */
    public static ProjectMemberHistory workspaceDeparture(ProjectMember member, long actorMemberId, Instant now) {
        ProjectMemberHistory history = new ProjectMemberHistory();
        history.projectMemberId = member.getProjectMemberId();
        history.eventType = "LEFT";
        history.fromPermissionLevel = member.getPermissionLevel();
        history.toPermissionLevel = member.getPermissionLevel();
        history.fromIsActive = true;
        history.toIsActive = false;
        history.changeSource = "WORKSPACE_MEMBERSHIP";
        history.changedByMemberId = actorMemberId;
        history.changedAt = now;
        return history;
    }

    /** 프로젝트 참여 또는 권한 변경의 변경 전후 값을 기록합니다. */
    public static ProjectMemberHistory record(ProjectMember member, String event, String beforePermission,
            Boolean beforeActive, Long actorMemberId, Instant now) {
        ProjectMemberHistory history = new ProjectMemberHistory();
        history.projectMemberId = member.getProjectMemberId();
        history.eventType = event;
        history.fromPermissionLevel = beforePermission;
        history.toPermissionLevel = member.getPermissionLevel();
        history.fromIsActive = beforeActive;
        history.toIsActive = member.isActive();
        history.changeSource = actorMemberId == null ? "SYSTEM" : "PROJECT_MEMBER_MANAGEMENT";
        history.changedByMemberId = actorMemberId;
        history.changedAt = now;
        return history;
    }

    /**
     * Project Member 이력 ID 값을 반환합니다.
     *
     * @return Project Member 이력 ID
     */
    public Long getProjectMemberHistoryId() {
        return projectMemberHistoryId;
    }

    /**
     * 대상 Project Member 값을 반환합니다.
     *
     * @return 대상 Project Member
     */
    public Long getProjectMemberId() {
        return projectMemberId;
    }

    /**
     * BASELINE / JOINED / REJOINED / PERMISSION_CHANGED / LEFT 값을 반환합니다.
     *
     * @return BASELINE / JOINED / REJOINED / PERMISSION_CHANGED / LEFT
     */
    public String getEventType() {
        return eventType;
    }

    /**
     * 변경 전 EDIT / VIEW 값을 반환합니다.
     *
     * @return 변경 전 EDIT / VIEW
     */
    public String getFromPermissionLevel() {
        return fromPermissionLevel;
    }

    /**
     * 변경 후 EDIT / VIEW 값을 반환합니다.
     *
     * @return 변경 후 EDIT / VIEW
     */
    public String getToPermissionLevel() {
        return toPermissionLevel;
    }

    /**
     * 변경 전 참여 활성 상태 값을 반환합니다.
     *
     * @return 변경 전 참여 활성 상태
     */
    public Boolean getFromIsActive() {
        return fromIsActive;
    }

    /**
     * 변경 후 참여 활성 상태 값을 반환합니다.
     *
     * @return 변경 후 참여 활성 상태
     */
    public boolean isToIsActive() {
        return toIsActive;
    }

    /**
     * SYSTEM / PROJECT_MEMBER_MANAGEMENT / WORKSPACE_MEMBERSHIP 값을 반환합니다.
     *
     * @return SYSTEM / PROJECT_MEMBER_MANAGEMENT / WORKSPACE_MEMBERSHIP
     */
    public String getChangeSource() {
        return changeSource;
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
     * 사건 발생 시각 값을 반환합니다.
     *
     * @return 사건 발생 시각
     */
    public Instant getChangedAt() {
        return changedAt;
    }

    /**
     * 대상 Project Member 참조를 반환합니다.
     *
     * @return 대상 Project Member
     */
    public ProjectMember getProjectMember() {
        return projectMember;
    }

    /**
     * 처리자 참조를 반환합니다.
     *
     * @return 처리자 또는 연결되지 않은 경우 null
     */
    public WorkspaceMember getChangedByMember() {
        return changedByMember;
    }
}
