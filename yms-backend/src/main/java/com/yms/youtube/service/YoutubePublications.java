package com.yms.youtube.service;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.channel.entity.Channel;
import com.yms.project.entity.VideoProject;
import com.yms.video.service.VideoAccess;
import com.yms.video.service.VideoAccess.Scope;
import com.yms.youtube.entity.VideoPerformance;
import com.yms.youtube.entity.YoutubePublication;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.TypedQuery;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 게시물의 채널 경계, 접근 범위 및 공통 상태 충돌을 검사합니다. */
@Service
public class YoutubePublications {
    private static final String DUPLICATE_INDEX = "uq_youtube_publications_workspace_id_youtube_video_id";
    private final EntityManager entities;
    private final VideoAccess access;
    private final TransactionTemplate read;

    /** 게시물 조회, 중복 등록 확인에 사용할 트랜잭션을 구성합니다. */
    public YoutubePublications(EntityManager entities, VideoAccess access, PlatformTransactionManager transactions) {
        this.entities = entities;
        this.access = access;
        this.read = new TransactionTemplate(transactions);
        this.read.setReadOnly(true);
    }

    /** 현재 사용자가 읽을 수 있는 소속 콘텐츠와 게시물을 한꺼번에 확인합니다. */
    public Located read(long userId, long publicationId) {
        YoutubePublication publication = entities.find(YoutubePublication.class, publicationId);
        if (publication == null) {
            throw new ApiException(ApiErrorCode.PUBLICATION_NOT_FOUND);
        }
        Scope scope = access.read(userId, publication.getVideoContentId(), ApiErrorCode.PUBLICATION_NOT_FOUND);
        return new Located(publication, scope);
    }

    /** 요청한 게시물의 영상 결과물 및 채널 식별자를 직접 가져와 잠금 대상을 정합니다. */
    public Location location(long publicationId) {
        return entities.createQuery("""
                SELECT p.workspaceId, p.videoContentId, p.channelId FROM YoutubePublication p WHERE p.publicationId = :id
                """, Object[].class).setParameter("id", publicationId).getResultStream()
                .map(row -> new Location((Long) row[0], (Long) row[1], (Long) row[2]))
                .findFirst().orElseThrow(() -> new ApiException(ApiErrorCode.PUBLICATION_NOT_FOUND));
    }

    /** 외부 검증 전에 영상 결과물과 채널의 현재 게시물을 조회합니다. */
    public Optional<YoutubePublication> currentForChannel(long contentId, long channelId) {
        return entities.createQuery("""
                SELECT p FROM YoutubePublication p
                WHERE p.videoContentId = :content AND p.currentChannelId = :channel
                """, YoutubePublication.class).setParameter("content", contentId).setParameter("channel", channelId)
                .getResultList().stream().findFirst();
    }

    /** 상위 콘텐츠 잠금 후 그 콘텐츠의 게시물 행 전부를 ID 오름차순으로 잠급니다. */
    public List<YoutubePublication> lockForContent(long contentId) {
        return entities.createQuery("""
                SELECT p FROM YoutubePublication p WHERE p.videoContentId = :id ORDER BY p.publicationId
                """, YoutubePublication.class).setParameter("id", contentId)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE).getResultList();
    }

    /** 최신 상태를 확인할 게시물을 PK로 잠급니다. */
    public YoutubePublication lockPublication(long publicationId) {
        YoutubePublication post = entities.find(YoutubePublication.class, publicationId, LockModeType.PESSIMISTIC_WRITE);
        if (post == null) {
            throw new ApiException(ApiErrorCode.PUBLICATION_NOT_FOUND);
        }
        return post;
    }

    /** 같은 제작팀의 활성 게시 채널을 확인하고 변경 흐름에서 선택적으로 잠급니다. */
    public Channel activeChannel(long workspaceId, long channelId, boolean lock) {
        TypedQuery<Channel> query = entities.createQuery("""
                SELECT c FROM Channel c WHERE c.workspaceId = :workspace AND c.channelId = :id AND c.isActive = true
                """, Channel.class).setParameter("workspace", workspaceId).setParameter("id", channelId);
        if (lock) {
            query.setLockMode(LockModeType.PESSIMISTIC_WRITE);
        }
        return query.getResultStream().findFirst().orElseThrow(() -> new ApiException(ApiErrorCode.CHANNEL_NOT_FOUND));
    }

    /** 보관된 게시물의 채널도 원래 표시명을 이력과 충돌 응답에 사용합니다. */
    public String channelName(long channelId) {
        return entities.createQuery("SELECT c.name FROM Channel c WHERE c.channelId = :id", String.class)
                .setParameter("id", channelId).getSingleResult();
    }

    /** 버전 충돌은 상태 변경에 앞서 공통 오류로 적용합니다. */
    public void requireVersion(YoutubePublication publication, long version) {
        if (publication.getVersion() != version) {
            throw new ApiException(ApiErrorCode.YOUTUBE_PUBLICATION_VERSION_CONFLICT);
        }
    }

    /** 공개 지표 변경이나 채널 이동을 수행할 현재 게시물인지 확인합니다. */
    public void requireCurrent(YoutubePublication publication) {
        if (!"CURRENT".equals(publication.getLifecycleStatus())) {
            throw new ApiException(ApiErrorCode.PUBLICATION_NOT_CURRENT);
        }
    }

    /** 대소문자를 보존하여 이미 등록된 영상의 이동 위치를 조회 범위에 맞춰 반환합니다. */
    public void rejectDuplicate(long userId, long workspaceId, String videoId) {
        YoutubePublication duplicate = entities.createQuery("""
                SELECT p FROM YoutubePublication p WHERE p.workspaceId = :workspace AND p.youtubeVideoId = :videoId
                """, YoutubePublication.class).setParameter("workspace", workspaceId).setParameter("videoId", videoId)
                .getResultStream().findFirst().orElse(null);
        if (duplicate != null) {
            throw duplicate(userId, duplicate);
        }
    }

    /** 서로 다른 영상·채널에 대한 동시 등록도 DB 제약 충돌 후 같은 오류 데이터로 통일합니다. */
    public RuntimeException translateDuplicate(long userId, long workspaceId, String videoId, RuntimeException failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation
                    && violation.getConstraintName() != null && violation.getConstraintName().contains(DUPLICATE_INDEX)) {
                return read.execute(status -> {
                    try {
                        rejectDuplicate(userId, workspaceId, videoId);
                        return failure;
                    } catch (ApiException duplicate) {
                        return duplicate;
                    }
                });
            }
        }
        return failure;
    }

    /** 조회 이후 응답 또는 갱신에 사용하는 단일 게시물의 성과를 가져옵니다. */
    public Optional<VideoPerformance> performance(long publicationId) {
        return performanceQuery(publicationId).getResultStream().findFirst();
    }

    /** 동기화 저장과 보관 기간 정리가 같은 지표 행을 갱신할 경우 최신 값을 잠급니다. */
    public Optional<VideoPerformance> lockPerformance(long publicationId) {
        return performanceQuery(publicationId).setLockMode(LockModeType.PESSIMISTIC_WRITE).getResultStream().findFirst();
    }

    private TypedQuery<VideoPerformance> performanceQuery(long publicationId) {
        return entities.createQuery("""
                SELECT p FROM VideoPerformance p WHERE p.publicationId = :id
                """, VideoPerformance.class).setParameter("id", publicationId);
    }

    private ApiException duplicate(long userId, YoutubePublication duplicate) {
        try {
            Scope scope = access.read(userId, duplicate.getVideoContentId(), ApiErrorCode.VIDEO_CONTENT_NOT_FOUND);
            VideoProject representative = scope.connected().stream().map(scope.projects()::get)
                    .filter(project -> project != null && access.readable(scope.actor(), project))
                    .min(Comparator.comparing((VideoProject project) -> !project.getProjectId().equals(scope.content().getPrimaryProjectId()))
                            .thenComparing(VideoProject::getProjectId)).orElseThrow();
            String channelName = channelName(duplicate.getChannelId());
            DuplicateLocation location = new DuplicateLocation(true, scope.content().getVideoContentId(),
                    scope.content().getTitle(), representative.getProjectId(), representative.getTitle(), channelName);
            return ApiException.withData(ApiErrorCode.DUPLICATE_YOUTUBE_VIDEO, location);
        } catch (ApiException hidden) {
            if (hidden.code() != ApiErrorCode.VIDEO_CONTENT_NOT_FOUND) {
                throw hidden;
            }
            return ApiException.withData(ApiErrorCode.DUPLICATE_YOUTUBE_VIDEO, Map.of("canAccess", false));
        }
    }

    /** 검증한 사용자에게 보이는 게시물의 현재 영상 범위입니다. */
    public record Located(YoutubePublication publication, Scope scope) {
    }

    /** 잠글 게시물과 영상 결과물, 채널의 물리적 위치입니다. */
    public record Location(long workspaceId, long contentId, long channelId) {
    }

    /** 중복된 영상을 이미 조회할 수 있는 경우에만 반환하는 이동 정보입니다. */
    public record DuplicateLocation(boolean canAccess, long videoContentId, String contentTitle, long projectId,
            String projectTitle, String channelName) {
    }
}
