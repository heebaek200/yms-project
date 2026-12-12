package com.yms.youtube.entity;

import com.yms.channel.entity.Channel;
import com.yms.video.entity.VideoContent;
import com.yms.workspace.entity.Workspace;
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
import java.time.Instant;

/** 영상 결과물의 개별 YouTube 게시물입니다. */
@Entity
@Table(name = "youtube_publications")
public class YoutubePublication {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "publication_id", nullable = false)
    private Long publicationId;

    @Column(name = "workspace_id", nullable = false)
    private Long workspaceId;

    @Column(name = "video_content_id", nullable = false)
    private Long videoContentId;

    @Column(name = "channel_id", nullable = false)
    private Long channelId;

    @Column(name = "youtube_video_id", nullable = false, length = 11)
    private String youtubeVideoId;

    @Column(name = "lifecycle_status", nullable = false, length = 20)
    private String lifecycleStatus;

    @Column(name = "current_channel_id", insertable = false, updatable = false)
    private Long currentChannelId;

    @Column(name = "removal_reason", length = 20)
    private String removalReason;

    @Column(name = "superseded_by_publication_id")
    private Long supersededByPublicationId;

    @Column(name = "published_at", columnDefinition = "DATETIME")
    private Instant publishedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false, columnDefinition = "DATETIME")
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "workspace_id", insertable = false, updatable = false)
    private Workspace workspace;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "video_content_id", insertable = false, updatable = false)
    private VideoContent videoContent;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "channel_id", insertable = false, updatable = false)
    private Channel channel;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "superseded_by_publication_id", insertable = false, updatable = false)
    private YoutubePublication supersededByPublication;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected YoutubePublication() {
    }

    /** 공개 검증을 통과한 영상의 현재 게시물을 생성합니다. */
    public YoutubePublication(long workspaceId, long contentId, long channelId, String videoId,
            Instant publishedAt, Instant now) {
        this.workspaceId = workspaceId;
        this.videoContentId = contentId;
        this.channelId = channelId;
        this.youtubeVideoId = videoId;
        this.publishedAt = publishedAt;
        this.createdAt = now;
        restore();
    }

    /** 일반 정보 수정을 적용합니다. 호출자가 채널 이동의 현재 상태 제약을 검사합니다. */
    public void changeDetails(long channelId, Instant publishedAt) {
        this.channelId = channelId;
        this.publishedAt = publishedAt;
    }

    /** 기존 종료·대체 관계를 없애고 현재 게시물로 복원합니다. */
    public void restore() {
        this.lifecycleStatus = "CURRENT";
        this.removalReason = null;
        this.supersededByPublicationId = null;
    }

    /** 게시를 종료하고 종료 사유를 보존합니다. */
    public void markRemoved(String reason) {
        this.lifecycleStatus = "REMOVED";
        this.removalReason = reason;
        this.supersededByPublicationId = null;
    }

    /** 현재 게시물을 새 게시물로 대체합니다. */
    public void supersede(long successorId) {
        this.lifecycleStatus = "SUPERSEDED";
        this.removalReason = null;
        this.supersededByPublicationId = successorId;
    }

    /**
     * YouTube 게시물 ID 값을 반환합니다.
     *
     * @return YouTube 게시물 ID
     */
    public Long getPublicationId() {
        return publicationId;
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
     * 게시된 영상 결과물 값을 반환합니다.
     *
     * @return 게시된 영상 결과물
     */
    public Long getVideoContentId() {
        return videoContentId;
    }

    /**
     * 실제 게시 Channel 값을 반환합니다.
     *
     * @return 실제 게시 Channel
     */
    public Long getChannelId() {
        return channelId;
    }

    /**
     * 대소문자를 보존하는 YouTube Video ID 값을 반환합니다.
     *
     * @return 대소문자를 보존하는 YouTube Video ID
     */
    public String getYoutubeVideoId() {
        return youtubeVideoId;
    }

    /**
     * CURRENT / SUPERSEDED / REMOVED 값을 반환합니다.
     *
     * @return CURRENT / SUPERSEDED / REMOVED
     */
    public String getLifecycleStatus() {
        return lifecycleStatus;
    }

    /**
     * CASE WHEN lifecycle_status = 'CURRENT' THEN channel_id ELSE NULL END 값을 반환합니다.
     *
     * @return CASE WHEN lifecycle_status = 'CURRENT' THEN channel_id ELSE NULL END
     */
    public Long getCurrentChannelId() {
        return currentChannelId;
    }

    /**
     * REMOVED 사유 값을 반환합니다.
     *
     * @return REMOVED 사유
     */
    public String getRemovalReason() {
        return removalReason;
    }

    /**
     * 이 게시물을 대체한 새 게시물 값을 반환합니다.
     *
     * @return 이 게시물을 대체한 새 게시물
     */
    public Long getSupersededByPublicationId() {
        return supersededByPublicationId;
    }

    /**
     * 실제 게시 일시 값을 반환합니다.
     *
     * @return 실제 게시 일시
     */
    public Instant getPublishedAt() {
        return publishedAt;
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
     * 등록 시각 값을 반환합니다.
     *
     * @return 등록 시각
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
     * 게시된 영상 결과물 참조를 반환합니다.
     *
     * @return 게시된 영상 결과물
     */
    public VideoContent getVideoContent() {
        return videoContent;
    }

    /**
     * 실제 게시 Channel 참조를 반환합니다.
     *
     * @return 실제 게시 Channel
     */
    public Channel getChannel() {
        return channel;
    }

    /**
     * 이 게시물을 대체한 새 게시물 참조를 반환합니다.
     *
     * @return 이 게시물을 대체한 새 게시물 또는 연결되지 않은 경우 null
     */
    public YoutubePublication getSupersededByPublication() {
        return supersededByPublication;
    }
}
