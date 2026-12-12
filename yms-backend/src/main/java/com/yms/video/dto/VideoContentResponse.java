package com.yms.video.dto;

import java.time.Instant;
import java.util.List;

/** 접근 가능한 연결, 대표의 이력과 게시물별 공개 지표를 담은 영상 결과물입니다. */
public record VideoContentResponse(long videoContentId, String title, String videoType, long version,
                                   Long primaryProjectId, List<Long> connectedProjectIds, int connectedProjectCount,
                                   List<PrimaryChange> primaryProjectHistory, List<Publication> publications) {
    /** 변경 시점의 대표와 그룹을 담은 이력입니다. */
    public record PrimaryChange(Long fromProjectId, String fromProjectName, long toProjectId, String toProjectName,
                                Long fromProjectGroupId, String fromProjectGroupName, Long toProjectGroupId,
                                String toProjectGroupName, String changedByName, Instant changedAt, String reasonType,
                                String reason) {
    }

    /** 콘텐츠에 속하는 공개 YouTube 게시물과 생명주기 이력입니다. */
    public record Publication(long publicationId, long channelId, String channelName, long version,
                              String youtubeVideoId, String youtubeVideoUrl, String lifecycleStatus,
                              String removalReason, Long supersededByPublicationId, Instant publishedAt, Instant createdAt,
                              Performance performance, List<PublicationChange> statusHistory) {
    }

    /** 마지막 성공 데이터와 동기화 시점 또는 실패 기록입니다. */
    public record Performance(Long viewCount, Long likeCount, Long commentCount, String syncStatus,
                              Instant lastAttemptedAt, Instant lastSuccessAt, String lastErrorMessage) {
    }

    /** 게시물 생명주기 변경 이력입니다. */
    public record PublicationChange(String fromStatus, String toStatus, String fromRemovalReason, String toRemovalReason,
                                    Long relatedPublicationId, String changedByName, Instant changedAt, String reason) {
    }
}
