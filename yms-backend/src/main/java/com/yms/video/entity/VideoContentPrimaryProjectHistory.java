package com.yms.video.entity;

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
import java.time.Instant;

/** 영상 결과물의 대표 프로젝트 변경 이력입니다. */
@Entity
@Table(name = "video_content_primary_project_histories")
public class VideoContentPrimaryProjectHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "primary_project_history_id", nullable = false)
    private Long primaryProjectHistoryId;

    @Column(name = "video_content_id", nullable = false)
    private Long videoContentId;

    @Column(name = "from_project_id")
    private Long fromProjectId;

    @Column(name = "to_project_id", nullable = false)
    private Long toProjectId;

    @Column(name = "from_project_group_id")
    private Long fromProjectGroupId;

    @Column(name = "to_project_group_id")
    private Long toProjectGroupId;

    @Column(name = "change_reason_type", length = 40)
    private String changeReasonType;

    @Column(name = "change_reason", length = 255)
    private String changeReason;

    @Column(name = "changed_by_member_id", nullable = false)
    private Long changedByMemberId;

    @Column(name = "changed_at", nullable = false, columnDefinition = "DATETIME")
    private Instant changedAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "video_content_id", insertable = false, updatable = false)
    private VideoContent videoContent;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "from_project_id", insertable = false, updatable = false)
    private VideoProject fromProject;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "to_project_id", insertable = false, updatable = false)
    private VideoProject toProject;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "changed_by_member_id", insertable = false, updatable = false)
    private WorkspaceMember changedByMember;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected VideoContentPrimaryProjectHistory() {
    }

    /** 대표 프로젝트와 당시 그룹을 기록합니다. 사용자가 입력하지 않은 시스템 사유는 null입니다. */
    public VideoContentPrimaryProjectHistory(long contentId, Long fromProjectId, long toProjectId,
            Long fromGroupId, Long toGroupId, String reasonType, String reason, long actorMemberId, Instant now) {
        this.videoContentId = contentId;
        this.fromProjectId = fromProjectId;
        this.toProjectId = toProjectId;
        this.fromProjectGroupId = fromGroupId;
        this.toProjectGroupId = toGroupId;
        this.changeReasonType = reasonType;
        this.changeReason = reason;
        this.changedByMemberId = actorMemberId;
        this.changedAt = now;
    }

    /**
     * 대표 Project 변경 이력 ID 값을 반환합니다.
     *
     * @return 대표 Project 변경 이력 ID
     */
    public Long getPrimaryProjectHistoryId() {
        return primaryProjectHistoryId;
    }

    /**
     * 대상 영상 결과물 값을 반환합니다.
     *
     * @return 대상 영상 결과물
     */
    public Long getVideoContentId() {
        return videoContentId;
    }

    /**
     * 이전 대표 Project 값을 반환합니다.
     *
     * @return 이전 대표 Project
     */
    public Long getFromProjectId() {
        return fromProjectId;
    }

    /**
     * 새 대표 Project 값을 반환합니다.
     *
     * @return 새 대표 Project
     */
    public Long getToProjectId() {
        return toProjectId;
    }

    /**
     * 변경 당시 이전 ProjectGroup ID 스냅샷 값을 반환합니다.
     *
     * @return 변경 당시 이전 ProjectGroup ID 스냅샷
     */
    public Long getFromProjectGroupId() {
        return fromProjectGroupId;
    }

    /**
     * 변경 당시 새 ProjectGroup ID 스냅샷 값을 반환합니다.
     *
     * @return 변경 당시 새 ProjectGroup ID 스냅샷
     */
    public Long getToProjectGroupId() {
        return toProjectGroupId;
    }

    /**
     * 사용자 대표 변경 사유 값을 반환합니다.
     *
     * @return 사용자 대표 변경 사유
     */
    public String getChangeReasonType() {
        return changeReasonType;
    }

    /**
     * 변경 사유 값을 반환합니다.
     *
     * @return 변경 사유
     */
    public String getChangeReason() {
        return changeReason;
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
     * 대상 영상 결과물 참조를 반환합니다.
     *
     * @return 대상 영상 결과물
     */
    public VideoContent getVideoContent() {
        return videoContent;
    }

    /**
     * 이전 대표 Project 참조를 반환합니다.
     *
     * @return 이전 대표 Project 또는 연결되지 않은 경우 null
     */
    public VideoProject getFromProject() {
        return fromProject;
    }

    /**
     * 새 대표 Project 참조를 반환합니다.
     *
     * @return 새 대표 Project
     */
    public VideoProject getToProject() {
        return toProject;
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
