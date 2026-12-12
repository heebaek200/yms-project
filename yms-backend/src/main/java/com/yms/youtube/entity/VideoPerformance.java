package com.yms.youtube.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import java.time.Instant;

/** YouTube 게시물의 공개 지표와 동기화 결과입니다. */
@Entity
@Table(name = "video_performances")
public class VideoPerformance {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "video_performance_id", nullable = false)
    private Long videoPerformanceId;

    @Column(name = "publication_id", nullable = false)
    private Long publicationId;

    @Column(name = "view_count")
    private Long viewCount;

    @Column(name = "like_count")
    private Long likeCount;

    @Column(name = "comment_count")
    private Long commentCount;

    @Column(name = "sync_status", nullable = false, length = 20)
    private String syncStatus;

    @Column(name = "last_attempted_at", columnDefinition = "DATETIME")
    private Instant lastAttemptedAt;

    @Column(name = "last_success_at", columnDefinition = "DATETIME")
    private Instant lastSuccessAt;

    @Column(name = "last_error_message", length = 500)
    private String lastErrorMessage;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "publication_id", insertable = false, updatable = false)
    private YoutubePublication publication;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected VideoPerformance() {
    }

    /** 첫 번째 동기화 결과를 저장할 게시물의 지표 행을 준비합니다. */
    public VideoPerformance(long publicationId) {
        this.publicationId = publicationId;
    }

    /** 외부 조회가 제공한 공개 지표와 최초 시도·성공 시각을 기록합니다. */
    public void recordSuccess(Long views, Long likes, Long comments, Instant attemptedAt, Instant now) {
        this.viewCount = views;
        this.likeCount = likes;
        this.commentCount = comments;
        this.syncStatus = "SUCCESS";
        this.lastAttemptedAt = attemptedAt;
        this.lastSuccessAt = now;
        this.lastErrorMessage = null;
    }

    /** 마지막 조회의 공개 오류를 기록하며 보관 기간 내의 성공값을 유지합니다. */
    public void recordError(Instant attemptedAt, String message, Instant cutoff) {
        this.syncStatus = "ERROR";
        this.lastAttemptedAt = attemptedAt;
        this.lastErrorMessage = message;
        if (this.lastSuccessAt != null && !this.lastSuccessAt.isAfter(cutoff)) {
            this.viewCount = null;
            this.likeCount = null;
            this.commentCount = null;
            this.lastSuccessAt = null;
        }
    }

    /**
     * 성과 ID 값을 반환합니다.
     *
     * @return 성과 ID
     */
    public Long getVideoPerformanceId() {
        return videoPerformanceId;
    }

    /**
     * 연결 YouTube 게시물 값을 반환합니다.
     *
     * @return 연결 YouTube 게시물
     */
    public Long getPublicationId() {
        return publicationId;
    }

    /**
     * 마지막 성공 조회수 값을 반환합니다.
     *
     * @return 마지막 성공 조회수
     */
    public Long getViewCount() {
        return viewCount;
    }

    /**
     * 마지막 성공 좋아요 수 값을 반환합니다.
     *
     * @return 마지막 성공 좋아요 수
     */
    public Long getLikeCount() {
        return likeCount;
    }

    /**
     * 마지막 성공 댓글 수 값을 반환합니다.
     *
     * @return 마지막 성공 댓글 수
     */
    public Long getCommentCount() {
        return commentCount;
    }

    /**
     * SUCCESS / ERROR 값을 반환합니다.
     *
     * @return SUCCESS / ERROR
     */
    public String getSyncStatus() {
        return syncStatus;
    }

    /**
     * 마지막 동기화 작업의 첫 외부 호출 시작 시각 값을 반환합니다.
     *
     * @return 마지막 동기화 작업의 첫 외부 호출 시작 시각
     */
    public Instant getLastAttemptedAt() {
        return lastAttemptedAt;
    }

    /**
     * 마지막 성공 시각 값을 반환합니다.
     *
     * @return 마지막 성공 시각
     */
    public Instant getLastSuccessAt() {
        return lastSuccessAt;
    }

    /**
     * 마지막 오류 요약 값을 반환합니다.
     *
     * @return 마지막 오류 요약
     */
    public String getLastErrorMessage() {
        return lastErrorMessage;
    }

    /**
     * 연결 YouTube 게시물 참조를 반환합니다.
     *
     * @return 연결 YouTube 게시물
     */
    public YoutubePublication getPublication() {
        return publication;
    }
}
