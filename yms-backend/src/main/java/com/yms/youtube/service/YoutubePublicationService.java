package com.yms.youtube.service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.integration.youtube.YouTubeClient;
import com.yms.video.dto.VideoContentResponse;
import com.yms.video.dto.VideoContentResponse.PublicationChange;
import com.yms.video.entity.VideoContent;
import com.yms.video.service.VideoAccess;
import com.yms.video.service.VideoAccess.Scope;
import com.yms.video.service.VideoContentReadService;
import com.yms.youtube.dto.PublicationRequests.EditValues;
import com.yms.youtube.dto.PublicationRequests.LifecycleValues;
import com.yms.youtube.dto.PublicationRequests.RegistrationValues;
import com.yms.youtube.dto.PublicationRequests.Replacement;
import com.yms.youtube.entity.YoutubePublication;
import com.yms.youtube.entity.YoutubePublicationStatusHistory;
import com.yms.youtube.service.YoutubePublications.Located;
import com.yms.youtube.service.YoutubePublications.Location;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** 공개 확인된 외부 게시물의 등록, 채널 이동, 종료와 복원을 원자적으로 저장합니다. */
@Service
public class YoutubePublicationService {
    private static final ApiErrorCode MISSING = ApiErrorCode.PUBLICATION_NOT_FOUND;
    private static final ApiErrorCode FORBIDDEN = ApiErrorCode.INSUFFICIENT_PROJECT_PERMISSIONS;
    private final EntityManager entities;
    private final VideoAccess access;
    private final YoutubePublications posts;
    private final VideoContentReadService views;
    private final YouTubeClient provider;
    private final Clock clock;
    private final TransactionTemplate read;
    private final TransactionTemplate write;

    /** 외부 공개 여부 확인과 짧은 데이터베이스 쓰기를 분리합니다. */
    public YoutubePublicationService(EntityManager entities, VideoAccess access, YoutubePublications posts,
            VideoContentReadService views, YouTubeClient provider, Clock clock, PlatformTransactionManager transactions) {
        this.entities = entities;
        this.access = access;
        this.posts = posts;
        this.views = views;
        this.provider = provider;
        this.clock = clock;
        this.read = new TransactionTemplate(transactions);
        this.read.setReadOnly(true);
        this.write = new TransactionTemplate(transactions);
        this.write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** 기존 콘텐츠에 공개 영상을 추가하고 확인된 CURRENT만 동시에 대체합니다. */
    public VideoContentResponse register(long userId, long contentId, RegistrationValues input) {
        ChannelPreview preview = read.execute(status -> {
            Scope scope = access.read(userId, contentId, ApiErrorCode.VIDEO_CONTENT_NOT_FOUND);
            if (!access.canManage(scope)) {
                throw new ApiException(ApiErrorCode.VIDEO_CONTENT_FORBIDDEN);
            }
            long workspaceId = scope.content().getWorkspaceId();
            long channelId = input.channelId() == null ? primaryChannel(scope) : input.channelId();
            posts.activeChannel(workspaceId, channelId, false);
            posts.rejectDuplicate(userId, workspaceId, input.videoId());
            replacement(posts.currentForChannel(contentId, channelId).orElse(null), channelId, input.replacement());
            return new ChannelPreview(workspaceId, channelId);
        });
        provider.requirePublicVideo(input.videoId());
        try {
            return write.execute(status -> {
                Scope scope = access.lock(userId, contentId, null,
                        () -> posts.activeChannel(preview.workspaceId(), preview.channelId(), true),
                        ApiErrorCode.VIDEO_CONTENT_NOT_FOUND, ApiErrorCode.VIDEO_CONTENT_FORBIDDEN);
                if (input.channelId() == null && preview.channelId() != primaryChannel(scope)) {
                    throw new ApiException(ApiErrorCode.VIDEO_CONTENT_VERSION_CONFLICT);
                }
                posts.rejectDuplicate(userId, preview.workspaceId(), input.videoId());
                List<YoutubePublication> locked = posts.lockForContent(contentId);
                YoutubePublication previous = replacement(locked, preview.channelId(), null, input.replacement());
                saveNew(scope.content(), preview.channelId(), input, previous, scope.actor().memberId(), now());
                return response(userId, scope);
            });
        } catch (RuntimeException failure) {
            throw posts.translateDuplicate(userId, preview.workspaceId(), input.videoId(), failure);
        }
    }

    /** 검증한 첫 게시물을 새 결과물의 생성 트랜잭션에 포함합니다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void registerInitial(VideoContent content, long channelId, RegistrationValues input, long actorId, Instant now) {
        saveNew(content, channelId, input, null, actorId, now);
    }

    /** 게시 일시와 CURRENT의 실제 게시 채널을 수정합니다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public VideoContentResponse edit(long userId, long publicationId, EditValues input) {
        Location location = posts.location(publicationId);
        Scope scope = access.lock(userId, location.contentId(), null, () -> {
            if (input.channelId() != null) {
                posts.activeChannel(location.workspaceId(), input.channelId(), true);
            }
        }, MISSING, FORBIDDEN);
        List<YoutubePublication> locked = posts.lockForContent(location.contentId());
        YoutubePublication post = requirePost(locked, publicationId);
        posts.requireVersion(post, input.version());
        long channelId = input.channelId() == null ? post.getChannelId() : input.channelId();
        if (channelId != post.getChannelId()) {
            posts.requireCurrent(post);
            if (locked.stream().anyMatch(p -> "SUPERSEDED".equals(p.getLifecycleStatus())
                    && p.getChannelId().equals(post.getChannelId())
                    && Objects.equals(p.getSupersededByPublicationId(), publicationId))) {
                throw new ApiException(ApiErrorCode.PUBLICATION_CHANNEL_CHANGE_HAS_PREDECESSORS);
            }
            YoutubePublication previous = replacement(locked, channelId, publicationId, input.replacement());
            supersede(previous, post, scope.actor().memberId(), now(), null);
        } else if (input.replacement() != null) {
            throw new ApiException(ApiErrorCode.INVALID_PUBLICATION_REPLACEMENT);
        }
        post.changeDetails(channelId, input.changesPublishedAt() ? input.publishedAt() : post.getPublishedAt());
        return response(userId, scope);
    }

    /** 사용자의 명시적인 입력으로만 게시를 종료하거나 CURRENT로 복원합니다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public VideoContentResponse lifecycle(long userId, long publicationId, LifecycleValues input) {
        Location location = posts.location(publicationId);
        Scope scope = access.lock(userId, location.contentId(), null, () -> {}, MISSING, FORBIDDEN);
        List<YoutubePublication> locked = posts.lockForContent(location.contentId());
        YoutubePublication post = requirePost(locked, publicationId);
        posts.requireVersion(post, input.version());
        String previousStatus = post.getLifecycleStatus();
        String previousRemoval = post.getRemovalReason();
        Long related = post.getSupersededByPublicationId();
        Instant now = now();
        if (input.restores()) {
            if ("CURRENT".equals(previousStatus)) {
                throw new ApiException(ApiErrorCode.PUBLICATION_ALREADY_CURRENT);
            }
            YoutubePublication previous = replacement(locked, post.getChannelId(), publicationId, input.replacement());
            if (previous != null) {
                related = previous.getPublicationId();
                supersede(previous, post, scope.actor().memberId(), now, input.reason());
            }
            post.restore();
        } else {
            if (input.replacement() != null) {
                throw new ApiException(ApiErrorCode.INVALID_PUBLICATION_REPLACEMENT);
            }
            if ("REMOVED".equals(previousStatus) && Objects.equals(previousRemoval, input.removalReason())) {
                return response(userId, scope);
            }
            post.markRemoved(input.removalReason());
        }
        history(post, previousStatus, previousRemoval, related, input.reason(), scope.actor().memberId(), now);
        return response(userId, scope);
    }

    /** 게시물 조회 권한을 확인한 다음 생성 시점부터의 생명주기 이력을 반환합니다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<PublicationChange> history(long userId, long publicationId) {
        Located located = posts.read(userId, publicationId);
        return views.publicationHistory(located.publication().getPublicationId());
    }

    private void saveNew(VideoContent content, long channelId, RegistrationValues input, YoutubePublication previous,
            long actorId, Instant now) {
        YoutubePublication post = new YoutubePublication(content.getWorkspaceId(), content.getVideoContentId(), channelId,
                input.videoId(), input.publishedAt(), now);
        if (previous != null) {
            // FK이 대체 행을 요구하므로 트랜잭션 내부에서 새 ID를 확보한 뒤 기존 CURRENT를 먼저 대체합니다.
            // 승격은 최초 등록의 버전을 유지하며 임시 상태는 이력이나 독자에게 노출되지 않습니다.
            post.markRemoved("INCORRECT");
            entities.persist(post);
            supersede(previous, post, actorId, now, null);
            entities.createQuery("""
                    UPDATE YoutubePublication p SET p.lifecycleStatus = 'CURRENT', p.removalReason = NULL
                    WHERE p.publicationId = :id
                    """).setParameter("id", post.getPublicationId()).executeUpdate();
            entities.refresh(post);
        } else {
            entities.persist(post);
        }
        history(post, null, null, previous == null ? null : previous.getPublicationId(), null, actorId, now);
    }

    private YoutubePublication replacement(List<YoutubePublication> locked, long channelId, Long excluded, Replacement choice) {
        YoutubePublication current = locked.stream().filter(p -> p.getChannelId() == channelId
                && "CURRENT".equals(p.getLifecycleStatus()) && !p.getPublicationId().equals(excluded)).findFirst().orElse(null);
        return replacement(current, channelId, choice);
    }

    private YoutubePublication replacement(YoutubePublication current, long channelId, Replacement choice) {
        if (choice == null && current != null) {
            throw ApiException.withData(ApiErrorCode.CURRENT_PUBLICATION_EXISTS, new CurrentPublication(
                    current.getPublicationId(), current.getVersion(), channelId,
                    posts.channelName(channelId), current.getYoutubeVideoId()));
        }
        if (choice != null) {
            if (current == null || current.getPublicationId() != choice.id()) {
                throw new ApiException(ApiErrorCode.INVALID_PUBLICATION_REPLACEMENT);
            }
            posts.requireVersion(current, choice.version());
        }
        return current;
    }

    private void supersede(YoutubePublication previous, YoutubePublication successor, long actorId, Instant now, String reason) {
        if (previous == null) {
            return;
        }
        previous.supersede(successor.getPublicationId());
        entities.flush();
        history(previous, "CURRENT", null, successor.getPublicationId(), reason, actorId, now);
    }

    private void history(YoutubePublication post, String from, String fromRemoval, Long related, String reason,
            long actorId, Instant now) {
        entities.persist(new YoutubePublicationStatusHistory(post, from, fromRemoval, related, reason, actorId, now));
    }

    private VideoContentResponse response(long userId, Scope scope) {
        entities.flush();
        return views.response(userId, scope.content(), scope.actor().manager());
    }

    private static YoutubePublication requirePost(List<YoutubePublication> locked, long publicationId) {
        return locked.stream().filter(p -> p.getPublicationId() == publicationId).findFirst()
                .orElseThrow(() -> new ApiException(MISSING));
    }

    private static long primaryChannel(Scope scope) {
        return scope.projects().get(scope.content().getPrimaryProjectId()).getChannelId();
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }

    private record ChannelPreview(long workspaceId, long channelId) {
    }

    /** 사용자의 확인을 받아야 하는 기존 CURRENT 게시물의 공개 정보입니다. */
    public record CurrentPublication(long publicationId, long version, long channelId, String channelName, String youtubeVideoId) {
    }
}
