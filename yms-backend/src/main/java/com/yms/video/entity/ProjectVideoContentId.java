package com.yms.video.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serial;
import java.io.Serializable;
import java.util.Objects;

/** 프로젝트와 영상 결과물의 연결의 복합 식별자입니다. */
@Embeddable
public class ProjectVideoContentId implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Column(name = "project_id", nullable = false)
    private Long projectId;

    @Column(name = "video_content_id", nullable = false)
    private Long videoContentId;

    /** JPA가 저장된 식별자를 복원할 때 사용합니다. */
    protected ProjectVideoContentId() {
    }

    /**
     * 복합 식별자를 구성합니다.
     *
     * @param projectId 연결 Project
     * @param videoContentId 연결 영상 결과물
     */
    public ProjectVideoContentId(Long projectId, Long videoContentId) {
        this.projectId = projectId;
        this.videoContentId = videoContentId;
    }

    /**
     * 연결 Project 값을 반환합니다.
     *
     * @return 연결 Project
     */
    public Long getProjectId() {
        return projectId;
    }

    /**
     * 연결 영상 결과물 값을 반환합니다.
     *
     * @return 연결 영상 결과물
     */
    public Long getVideoContentId() {
        return videoContentId;
    }

    /**
     * 키 값을 기준으로 같은 행의 식별자인지 비교합니다.
     *
     * @param other 비교할 객체
     * @return 키 값이 같으면 true
     */
    @Override
    public boolean equals(Object other) {
        return other instanceof ProjectVideoContentId id
                && Objects.equals(projectId, id.projectId)
                && Objects.equals(videoContentId, id.videoContentId);
    }

    /**
     * 키 값을 기반으로 해시 코드를 계산합니다.
     *
     * @return 복합 키의 해시 코드
     */
    @Override
    public int hashCode() {
        return Objects.hash(projectId, videoContentId);
    }
}
