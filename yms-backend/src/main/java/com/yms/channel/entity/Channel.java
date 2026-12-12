package com.yms.channel.entity;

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
import java.time.Instant;

/** 제작팀의 YouTube 채널입니다. */
@Entity
@Table(name = "channels")
public class Channel {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "channel_id", nullable = false)
    private Long channelId;

    @Column(name = "workspace_id", nullable = false)
    private Long workspaceId;

    @Column(name = "name", nullable = false, length = 150)
    private String name;

    @Column(name = "youtube_channel_id", length = 64)
    private String youtubeChannelId;

    @Column(name = "youtube_channel_url", length = 255)
    private String youtubeChannelUrl;

    @Column(name = "description", length = 500)
    private String description;

    @Column(name = "integration_status", nullable = false, length = 20)
    private String integrationStatus;

    @Column(name = "is_active", nullable = false)
    private boolean isActive;

    @Column(name = "created_by")
    private Long createdBy;

    @Column(name = "created_at", nullable = false, columnDefinition = "DATETIME")
    private Instant createdAt;

    @Column(name = "updated_by")
    private Long updatedBy;

    @Column(name = "updated_at", columnDefinition = "DATETIME")
    private Instant updatedAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "workspace_id", insertable = false, updatable = false)
    private Workspace workspace;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected Channel() {
    }

    /** YouTube 연결 없이 제작팀에서 사용할 활성 채널을 등록한다. */
    public static Channel register(long workspaceId, String name, String youtubeChannelId, String youtubeChannelUrl,
            String description, long userId, Instant now) {
        Channel channel = new Channel();
        channel.workspaceId = workspaceId;
        channel.name = name;
        channel.youtubeChannelId = youtubeChannelId;
        channel.youtubeChannelUrl = youtubeChannelUrl;
        channel.description = description;
        channel.integrationStatus = "MANUAL";
        channel.isActive = true;
        channel.createdBy = userId;
        channel.createdAt = now;
        return channel;
    }

    /** 채널 표시 정보와 활성 상태를 변경하고 연결 검증 상태를 보존한다. */
    public void changeDetails(String name, String youtubeChannelId, String youtubeChannelUrl, String description,
            boolean active, long userId, Instant now) {
        this.name = name;
        this.youtubeChannelId = youtubeChannelId;
        this.youtubeChannelUrl = youtubeChannelUrl;
        this.description = description;
        isActive = active;
        updatedBy = userId;
        updatedAt = now;
    }

    /**
     * Channel ID 값을 반환합니다.
     *
     * @return Channel ID
     */
    public Long getChannelId() {
        return channelId;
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
     * 채널명 값을 반환합니다.
     *
     * @return 채널명
     */
    public String getName() {
        return name;
    }

    /**
     * 대소문자를 보존하는 YouTube Channel ID 값을 반환합니다.
     *
     * @return 대소문자를 보존하는 YouTube Channel ID
     */
    public String getYoutubeChannelId() {
        return youtubeChannelId;
    }

    /**
     * 채널 URL 값을 반환합니다.
     *
     * @return 채널 URL
     */
    public String getYoutubeChannelUrl() {
        return youtubeChannelUrl;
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
     * MANUAL / CONNECTED / DISCONNECTED / ERROR 값을 반환합니다.
     *
     * @return MANUAL / CONNECTED / DISCONNECTED / ERROR
     */
    public String getIntegrationStatus() {
        return integrationStatus;
    }

    /**
     * 신규 Project에서 사용 가능 여부 값을 반환합니다.
     *
     * @return 신규 Project에서 사용 가능 여부
     */
    public boolean isActive() {
        return isActive;
    }

    /**
     * 등록 사용자 값을 반환합니다.
     *
     * @return 등록 사용자
     */
    public Long getCreatedBy() {
        return createdBy;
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
     * 수정 사용자 값을 반환합니다.
     *
     * @return 수정 사용자
     */
    public Long getUpdatedBy() {
        return updatedBy;
    }

    /**
     * 수정 시각 값을 반환합니다.
     *
     * @return 수정 시각
     */
    public Instant getUpdatedAt() {
        return updatedAt;
    }

    /**
     * 소속 Workspace 참조를 반환합니다.
     *
     * @return 소속 Workspace
     */
    public Workspace getWorkspace() {
        return workspace;
    }
}
