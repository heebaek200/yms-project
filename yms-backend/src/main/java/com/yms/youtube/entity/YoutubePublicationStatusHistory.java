package com.yms.youtube.entity;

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

/** YouTube 게시물의 생명주기 변경 이력입니다. */
@Entity
@Table(name = "youtube_publication_status_histories")
public class YoutubePublicationStatusHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "publication_status_history_id", nullable = false)
    private Long publicationStatusHistoryId;

    @Column(name = "publication_id", nullable = false)
    private Long publicationId;

    @Column(name = "from_status", length = 20)
    private String fromStatus;

    @Column(name = "to_status", nullable = false, length = 20)
    private String toStatus;

    @Column(name = "from_removal_reason", length = 20)
    private String fromRemovalReason;

    @Column(name = "to_removal_reason", length = 20)
    private String toRemovalReason;

    @Column(name = "related_publication_id")
    private Long relatedPublicationId;

    @Column(name = "change_reason", length = 255)
    private String changeReason;

    @Column(name = "changed_by_member_id", nullable = false)
    private Long changedByMemberId;

    @Column(name = "changed_at", nullable = false, columnDefinition = "DATETIME")
    private Instant changedAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "publication_id", insertable = false, updatable = false)
    private YoutubePublication publication;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "related_publication_id", insertable = false, updatable = false)
    private YoutubePublication relatedPublication;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "changed_by_member_id", insertable = false, updatable = false)
    private WorkspaceMember changedByMember;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected YoutubePublicationStatusHistory() {
    }

    /** 게시 상태와 종료 사유, 관련 게시물, 변경자를 업무 이력으로 남깁니다. */
    public YoutubePublicationStatusHistory(YoutubePublication publication, String previousStatus,
            String previousRemovalReason, Long relatedPublicationId, String reason, long actorMemberId, Instant now) {
        this.publicationId = publication.getPublicationId();
        this.fromStatus = previousStatus;
        this.toStatus = publication.getLifecycleStatus();
        this.fromRemovalReason = previousRemovalReason;
        this.toRemovalReason = publication.getRemovalReason();
        this.relatedPublicationId = relatedPublicationId;
        this.changeReason = reason;
        this.changedByMemberId = actorMemberId;
        this.changedAt = now;
    }

    /**
     * 게시물 상태 변경 이력 ID 값을 반환합니다.
     *
     * @return 게시물 상태 변경 이력 ID
     */
    public Long getPublicationStatusHistoryId() {
        return publicationStatusHistoryId;
    }

    /**
     * 대상 게시물 값을 반환합니다.
     *
     * @return 대상 게시물
     */
    public Long getPublicationId() {
        return publicationId;
    }

    /**
     * 이전 상태 값을 반환합니다.
     *
     * @return 이전 상태
     */
    public String getFromStatus() {
        return fromStatus;
    }

    /**
     * 변경 상태 값을 반환합니다.
     *
     * @return 변경 상태
     */
    public String getToStatus() {
        return toStatus;
    }

    /**
     * 변경 전 REMOVED 사유 값을 반환합니다.
     *
     * @return 변경 전 REMOVED 사유
     */
    public String getFromRemovalReason() {
        return fromRemovalReason;
    }

    /**
     * 변경 후 REMOVED 사유 값을 반환합니다.
     *
     * @return 변경 후 REMOVED 사유
     */
    public String getToRemovalReason() {
        return toRemovalReason;
    }

    /**
     * 대체 또는 복원에 관련된 게시물 값을 반환합니다.
     *
     * @return 대체 또는 복원에 관련된 게시물
     */
    public Long getRelatedPublicationId() {
        return relatedPublicationId;
    }

    /**
     * 사용자 입력 또는 시스템 기록 사유 값을 반환합니다.
     *
     * @return 사용자 입력 또는 시스템 기록 사유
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
     * 대상 게시물 참조를 반환합니다.
     *
     * @return 대상 게시물
     */
    public YoutubePublication getPublication() {
        return publication;
    }

    /**
     * 대체 또는 복원에 관련된 게시물 참조를 반환합니다.
     *
     * @return 대체 또는 복원에 관련된 게시물 또는 연결되지 않은 경우 null
     */
    public YoutubePublication getRelatedPublication() {
        return relatedPublication;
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
