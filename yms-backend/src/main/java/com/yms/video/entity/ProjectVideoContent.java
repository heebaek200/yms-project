package com.yms.video.entity;

import com.yms.project.entity.VideoProject;
import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;

/** 프로젝트와 영상 결과물의 연결입니다. */
@Entity
@Table(name = "project_video_contents")
public class ProjectVideoContent {

    @EmbeddedId
    private ProjectVideoContentId id;

    @Column(name = "linked_at", nullable = false, columnDefinition = "DATETIME")
    private Instant linkedAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "project_id", insertable = false, updatable = false)
    private VideoProject project;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "video_content_id", insertable = false, updatable = false)
    private VideoContent videoContent;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected ProjectVideoContent() {
    }

    /** 프로젝트와 결과물의 연결과 최초 연결 시각을 기록합니다. */
    public ProjectVideoContent(long projectId, long videoContentId, Instant linkedAt) {
        this.id = new ProjectVideoContentId(projectId, videoContentId);
        this.linkedAt = linkedAt;
    }

    /**
     * 행의 복합 식별자를 반환합니다.
     *
     * @return 복합 식별자
     */
    public ProjectVideoContentId getId() {
        return id;
    }

    /**
     * 연결 시각 값을 반환합니다.
     *
     * @return 연결 시각
     */
    public Instant getLinkedAt() {
        return linkedAt;
    }

    /**
     * 연결 Project 참조를 반환합니다.
     *
     * @return 연결 Project
     */
    public VideoProject getProject() {
        return project;
    }

    /**
     * 연결 영상 결과물 참조를 반환합니다.
     *
     * @return 연결 영상 결과물
     */
    public VideoContent getVideoContent() {
        return videoContent;
    }
}
