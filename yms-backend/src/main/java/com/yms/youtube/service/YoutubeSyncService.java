package com.yms.youtube.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.integration.youtube.YouTubeClient;
import com.yms.integration.youtube.YouTubeClient.Metrics;
import com.yms.video.service.VideoAccess;
import com.yms.video.service.VideoAccess.Actor;
import com.yms.video.service.VideoAccess.Locked;
import com.yms.youtube.entity.VideoPerformance;
import com.yms.youtube.entity.YoutubePublication;
import com.yms.youtube.service.YoutubePublications.Located;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 공개 성과 동기화의 단일 외부 호출과 버전·권한이 유효한 저장을 조정합니다. */
@Service
public class YoutubeSyncService {
    private static final Duration SUCCESS_REUSE = Duration.ofSeconds(60);
    private static final Duration MAXIMUM_RETENTION = Duration.ofDays(30);
    private static final ApiErrorCode FORBIDDEN = ApiErrorCode.INSUFFICIENT_PROJECT_PERMISSIONS;
    private static final ApiErrorCode MISSING = ApiErrorCode.PUBLICATION_NOT_FOUND;
    private final Map<Long, Flight> flights = new ConcurrentHashMap<>();
    private final EntityManager entities;
    private final VideoAccess access;
    private final YoutubePublications posts;
    private final YouTubeClient provider;
    private final Clock clock;
    private final TransactionTemplate read;
    private final TransactionTemplate write;

    /** 진행 중인 호출을 공유하며 외부 조회와 저장에 별도의 트랜잭션 경계를 둡니다. */
    public YoutubeSyncService(EntityManager entities, VideoAccess access, YoutubePublications posts, YouTubeClient provider,
            Clock clock, PlatformTransactionManager transactions) {
        this.entities = entities;
        this.access = access;
        this.posts = posts;
        this.provider = provider;
        this.clock = clock;
        this.read = new TransactionTemplate(transactions);
        this.read.setReadOnly(true);
        this.write = new TransactionTemplate(transactions);
        this.write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** 동일 게시물의 진행 중인 결과 또는 60초 이내의 최근 성공값을 요청자 권한 아래 반환합니다. */
    public Synced sync(long userId, long publicationId) {
        Target target = read.execute(status -> target(userId, publicationId));
        if (target.recent() != null) {
            return target.recent();
        }
        Flight entry = new Flight(userId);
        Flight ongoing = flights.putIfAbsent(publicationId, entry);
        if (ongoing == null) {
            fetch(target, entry);
            ongoing = entry;
        } else {
            ongoing.join(userId);
        }
        Outcome outcome;
        try {
            outcome = await(ongoing);
        } finally {
            read.executeWithoutResult(status -> target(userId, publicationId));
        }
        if (outcome.failure() != null) {
            throw outcome.failure();
        }
        return outcome.result();
    }

    private void fetch(Target target, Flight flight) {
        try {
            // 먼저 끝난 동기화가 선행 조회와 작업 등록 사이에 커밋됐으면 새 외부 요청을 생략합니다.
            Synced cached = read.execute(status -> recent(target.publicationId()));
            if (cached != null) {
                flight.done.complete(new Outcome(cached, null));
                return;
            }
            Instant attemptedAt = now();
            Outcome fetched = query(target);
            Outcome written = write.execute(status -> persist(target, flight.seal(), attemptedAt, fetched));
            flight.done.complete(written);
        } catch (RuntimeException | Error failure) {
            flight.done.completeExceptionally(failure);
        } finally {
            flights.remove(target.publicationId(), flight);
        }
    }

    private Target target(long userId, long publicationId) {
        Located located = posts.read(userId, publicationId);
        YoutubePublication publication = located.publication();
        if (!access.canManage(located.scope())) {
            throw new ApiException(FORBIDDEN);
        }
        posts.requireCurrent(publication);
        return new Target(publicationId, publication.getVideoContentId(), publication.getWorkspaceId(),
                publication.getYoutubeVideoId(), publication.getVersion(), recent(publicationId));
    }

    private Outcome query(Target target) {
        try {
            Metrics metrics = provider.fetchMetrics(target.videoId());
            Synced fetched = new Synced(target.publicationId(), metrics.viewCount(), metrics.likeCount(),
                    metrics.commentCount(), now());
            return new Outcome(fetched, null);
        } catch (ApiException external) {
            return new Outcome(null, external);
        }
    }

    private Outcome persist(Target target, Set<Long> users, Instant attemptedAt, Outcome fetched) {
        Map<Long, Actor> actors = access.lockActors(users, target.workspaceId());
        Locked locked = access.lockContent(target.contentId(), target.workspaceId(), null, MISSING);
        YoutubePublication post = posts.lockPublication(target.publicationId());
        posts.requireCurrent(post);
        posts.requireVersion(post, target.version());
        if (actors.values().stream().noneMatch(actor -> access.canManage(locked.forActor(actor)))) {
            throw new ApiException(FORBIDDEN);
        }
        VideoPerformance performance = posts.lockPerformance(target.publicationId()).orElse(null);
        boolean first = performance == null;
        if (first) {
            performance = new VideoPerformance(target.publicationId());
        }
        if (fetched.failure() != null) {
            performance.recordError(attemptedAt, fetched.failure().code().message(), now().minus(MAXIMUM_RETENTION));
        } else {
            Synced result = fetched.result();
            performance.recordSuccess(result.viewCount(), result.likeCount(), result.commentCount(),
                    attemptedAt, result.lastSuccessAt());
        }
        if (first) {
            entities.persist(performance);
        }
        return fetched;
    }

    private Synced recent(long publicationId) {
        return posts.performance(publicationId).filter(row -> "SUCCESS".equals(row.getSyncStatus())
                        && row.getLastSuccessAt() != null && now().isBefore(row.getLastSuccessAt().plus(SUCCESS_REUSE)))
                .map(row -> new Synced(publicationId, row.getViewCount(), row.getLikeCount(), row.getCommentCount(),
                        row.getLastSuccessAt())).orElse(null);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }

    private static Outcome await(Flight flight) {
        try {
            return flight.done.join();
        } catch (CompletionException failure) {
            if (failure.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            throw failure;
        }
    }

    private static final class Flight {
        private final CompletableFuture<Outcome> done = new CompletableFuture<>();
        private final Set<Long> users = new HashSet<>();
        private boolean sealed;

        private Flight(long leader) {
            users.add(leader);
        }

        private synchronized void join(long userId) {
            if (!sealed) {
                users.add(userId);
            }
        }

        private synchronized Set<Long> seal() {
            sealed = true;
            return Set.copyOf(users);
        }
    }

    private record Target(long publicationId, long contentId, long workspaceId, String videoId, long version, Synced recent) {
    }

    private record Outcome(Synced result, ApiException failure) {
    }

    /** 화면에 반환하는 개별 게시물의 마지막 성공 공개 지표와 성공 시각입니다. */
    public record Synced(long publicationId, Long viewCount, Long likeCount, Long commentCount, Instant lastSuccessAt) {
    }
}
