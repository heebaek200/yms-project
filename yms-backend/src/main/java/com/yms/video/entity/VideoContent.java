package com.yms.video.entity;

import com.yms.project.entity.VideoProject;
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

/** 완성된 논리적 영상 결과물입니다. */
@Entity
@Table(name = "video_contents")
public class VideoContent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "video_content_id", nullable = false)
    private Long videoContentId;

    @Column(name = "workspace_id", nullable = false)
    private Long workspaceId;

    @Column(name = "primary_project_id", nullable = false)
    private Long primaryProjectId;

    @Column(name = "title", nullable = false, length = 150)
    private String title;

    @Column(name = "video_type", nullable = false, length = 20)
    private String videoType;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false, columnDefinition = "DATETIME")
    private Instant createdAt;

    @Column(name = "deleted_at", columnDefinition = "DATETIME")
    private Instant deletedAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "workspace_id", insertable = false, updatable = false)
    private Workspace workspace;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "primary_project_id", insertable = false, updatable = false)
    private VideoProject primaryProject;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected VideoContent() {
    }

    /** 게시 이전의 영상 결과물을 요청 프로젝트를 대표로 지정하여 생성합니다. */
    public VideoContent(long workspaceId, long projectId, String title, String videoType, Instant now) {
        this.workspaceId = workspaceId;
        this.primaryProjectId = projectId;
        this.title = title;
        this.videoType = videoType;
        this.createdAt = now;
    }

    /** 요청에 명시된 제목과 영상 유형만 변경합니다. */
    public void changeDetails(String title, String videoType) {
        if (title != null) {
            this.title = title;
        }
        if (videoType != null) {
            this.videoType = videoType;
        }
    }

    /** 검증된 연결 프로젝트를 새 대표로 지정합니다. */
    public void changePrimaryProject(long projectId) {
        this.primaryProjectId = projectId;
    }

    /**
     * 영상 결과물 ID 값을 반환합니다.
     *
     * @return 영상 결과물 ID
     */
    public Long getVideoContentId() {
        return videoContentId;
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
     * 콘텐츠의 대표 Project 값을 반환합니다.
     *
     * @return 콘텐츠의 대표 Project
     */
    public Long getPrimaryProjectId() {
        return primaryProjectId;
    }

    /**
     * 영상 결과물 제목 값을 반환합니다.
     *
     * @return 영상 결과물 제목
     */
    public String getTitle() {
        return title;
    }

    /**
     * LONG / SHORTS 값을 반환합니다.
     *
     * @return LONG / SHORTS
     */
    public String getVideoType() {
        return videoType;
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
     * 생성 시각 값을 반환합니다.
     *
     * @return 생성 시각
     */
    public Instant getCreatedAt() {
        return createdAt;
    }

    /**
     * 논리 삭제 시각 값을 반환합니다.
     *
     * @return 논리 삭제 시각
     */
    public Instant getDeletedAt() {
        return deletedAt;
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
     * 콘텐츠의 대표 Project 참조를 반환합니다.
     *
     * @return 콘텐츠의 대표 Project
     */
    public VideoProject getPrimaryProject() {
        return primaryProject;
    }
}
