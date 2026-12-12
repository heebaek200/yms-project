package com.yms.youtube.service;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.integration.youtube.YouTubeClient;
import com.yms.integration.youtube.YouTubeClient.Metrics;
import com.yms.video.service.VideoAccess;
import com.yms.video.service.VideoAccess.Actor;
import com.yms.video.service.VideoAccess.Locked;
import com.yms.video.service.VideoAccess.Scope;
import com.yms.youtube.entity.VideoPerformance;
import com.yms.youtube.entity.YoutubePublication;
import com.yms.youtube.repository.VideoPerformanceRepository;
import com.yms.youtube.service.YoutubePublications.Located;
import com.yms.youtube.service.YoutubeSyncService.Synced;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class YoutubeSyncServiceTest {
    private static final long FIRST_USER = 101;
    private static final long LATE_USER = 102;
    private static final long WORKSPACE = 201;
    private static final long CONTENT = 301;
    private static final long PUBLICATION = 401;
    private static final String VIDEO = "sampleVideo";
    private static final Instant NOW = Instant.parse("2026-12-12T09:00:00Z");

    private final VideoPerformanceRepository performances = mock(VideoPerformanceRepository.class);
    private final VideoAccess access = mock(VideoAccess.class);
    private final YoutubePublications posts = mock(YoutubePublications.class);
    private final YouTubeClient provider = mock(YouTubeClient.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final YoutubePublication publication = mock(YoutubePublication.class);
    private final Locked locked = new Locked(null, Map.of(), Set.of());
    private final Scope initialScope = locked.forActor(new Actor(501, "ADMIN"));
    private final Scope revokedScope = locked.forActor(new Actor(501, "MEMBER"));
    private final Actor activeEditor = new Actor(502, "MEMBER");
    private final Scope lateScope = locked.forActor(activeEditor);
    private final YoutubeSyncService sync = new YoutubeSyncService(performances, access, posts, provider,
            Clock.fixed(NOW, ZoneOffset.UTC), transactions);

    @BeforeEach
    void useOneCurrentPublication() {
        when(transactions.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
        when(publication.getVideoContentId()).thenReturn(CONTENT);
        when(publication.getWorkspaceId()).thenReturn(WORKSPACE);
        when(publication.getYoutubeVideoId()).thenReturn(VIDEO);
        when(posts.lockPublication(PUBLICATION)).thenReturn(publication);
        when(posts.performance(PUBLICATION)).thenReturn(Optional.empty());
        when(posts.lockPerformance(PUBLICATION)).thenReturn(Optional.empty());
        when(access.lockContent(CONTENT, WORKSPACE, null, ApiErrorCode.PUBLICATION_NOT_FOUND)).thenReturn(locked);
        when(access.canManage(initialScope)).thenReturn(true);
        when(access.canManage(lateScope)).thenReturn(true);
        when(provider.fetchMetrics(VIDEO)).thenReturn(new Metrics(500L, 10L, 0L));
    }

    @Test
    void requestJoiningDuringSaveCanCommitTheSharedMetricsWhenTheFirstRequesterLosesPermission() throws Exception {
        CountDownLatch firstSaveStarted = new CountDownLatch(1);
        CountDownLatch lateReadStarted = new CountDownLatch(1);
        CountDownLatch lateFinished = new CountDownLatch(1);
        when(posts.read(FIRST_USER, PUBLICATION)).thenReturn(new Located(publication, initialScope))
                .thenAnswer(call -> {
                    assertThat(lateFinished.await(5, TimeUnit.SECONDS)).isTrue();
                    return new Located(publication, revokedScope);
                });
        when(posts.read(LATE_USER, PUBLICATION)).thenAnswer(call -> {
            lateReadStarted.countDown();
            return new Located(publication, lateScope);
        });
        when(access.lockActors(Set.of(FIRST_USER), WORKSPACE)).thenAnswer(call -> {
            firstSaveStarted.countDown();
            assertThat(lateReadStarted.await(5, TimeUnit.SECONDS)).isTrue();
            return Map.of(FIRST_USER, revokedScope.actor());
        });
        when(access.lockActors(Set.of(LATE_USER), WORKSPACE)).thenReturn(Map.of(LATE_USER, activeEditor));

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<Synced> first = executor.submit(() -> sync.sync(FIRST_USER, PUBLICATION));
            try {
                assertThat(firstSaveStarted.await(5, TimeUnit.SECONDS)).isTrue();
                Future<Synced> late = executor.submit(() -> sync.sync(LATE_USER, PUBLICATION));
                assertThat(late.get(5, TimeUnit.SECONDS)).isEqualTo(new Synced(PUBLICATION, 500L, 10L, 0L, NOW));
            } finally {
                lateFinished.countDown();
            }
            assertThatExceptionOfType(ExecutionException.class).isThrownBy(() -> first.get(5, TimeUnit.SECONDS))
                    .withCauseInstanceOf(ApiException.class)
                    .satisfies(error -> assertThat(((ApiException) error.getCause()).code())
                            .isEqualTo(ApiErrorCode.INSUFFICIENT_PROJECT_PERMISSIONS));
        }

        verify(provider).fetchMetrics(VIDEO);
        ArgumentCaptor<VideoPerformance> saved = ArgumentCaptor.forClass(VideoPerformance.class);
        verify(performances).save(saved.capture());
        assertThat(saved.getValue().getPublicationId()).isEqualTo(PUBLICATION);
        assertThat(saved.getValue().getViewCount()).isEqualTo(500L);
        assertThat(saved.getValue().getLastAttemptedAt()).isEqualTo(NOW);
    }

    @Test
    void noMetricsAreSavedWhenTheOnlyRequesterLosesPermission() {
        when(posts.read(FIRST_USER, PUBLICATION)).thenReturn(new Located(publication, initialScope))
                .thenReturn(new Located(publication, revokedScope));
        when(access.lockActors(Set.of(FIRST_USER), WORKSPACE)).thenReturn(Map.of(FIRST_USER, revokedScope.actor()));

        assertThatExceptionOfType(ApiException.class).isThrownBy(() -> sync.sync(FIRST_USER, PUBLICATION))
                .satisfies(error -> assertThat(error.code()).isEqualTo(ApiErrorCode.INSUFFICIENT_PROJECT_PERMISSIONS));

        verify(provider).fetchMetrics(VIDEO);
        verifyNoInteractions(performances);
    }

    @Test
    void completedLookupDoesNotOutliveItsReuseWindowDuringFinalPermissionCheck() throws Exception {
        Clock clock = mock(Clock.class);
        AtomicReference<Instant> time = new AtomicReference<>(NOW);
        when(clock.instant()).thenAnswer(call -> time.get());
        YoutubeSyncService timedSync = new YoutubeSyncService(performances, access, posts, provider, clock,
                transactions);
        AtomicReference<VideoPerformance> stored = new AtomicReference<>();
        when(posts.performance(PUBLICATION)).thenAnswer(call -> Optional.ofNullable(stored.get()));
        when(posts.lockPerformance(PUBLICATION)).thenAnswer(call -> Optional.ofNullable(stored.get()));
        when(performances.save(any(VideoPerformance.class))).thenAnswer(call -> {
            VideoPerformance performance = call.getArgument(0, VideoPerformance.class);
            stored.set(performance);
            return performance;
        });
        when(provider.fetchMetrics(VIDEO)).thenReturn(new Metrics(500L, 10L, 0L), new Metrics(700L, 15L, 1L));
        when(access.lockActors(Set.of(FIRST_USER), WORKSPACE)).thenReturn(Map.of(FIRST_USER, initialScope.actor()));
        when(access.lockActors(Set.of(LATE_USER), WORKSPACE)).thenReturn(Map.of(LATE_USER, activeEditor));

        CountDownLatch finalReadStarted = new CountDownLatch(1);
        CountDownLatch resumeFinalRead = new CountDownLatch(1);
        when(posts.read(FIRST_USER, PUBLICATION)).thenReturn(new Located(publication, initialScope))
                .thenAnswer(call -> {
                    finalReadStarted.countDown();
                    assertThat(resumeFinalRead.await(5, TimeUnit.SECONDS)).isTrue();
                    return new Located(publication, initialScope);
                });
        when(posts.read(LATE_USER, PUBLICATION)).thenReturn(new Located(publication, lateScope));

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<Synced> first = executor.submit(() -> timedSync.sync(FIRST_USER, PUBLICATION));
            try {
                assertThat(finalReadStarted.await(5, TimeUnit.SECONDS)).isTrue();
                Instant expiration = NOW.plusSeconds(60);
                time.set(expiration);
                Future<Synced> next = executor.submit(() -> timedSync.sync(LATE_USER, PUBLICATION));
                assertThat(next.get(5, TimeUnit.SECONDS)).isEqualTo(new Synced(PUBLICATION, 700L, 15L, 1L, expiration));
            } finally {
                resumeFinalRead.countDown();
            }
            assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo(new Synced(PUBLICATION, 500L, 10L, 0L, NOW));
        }

        verify(provider, times(2)).fetchMetrics(VIDEO);
    }
}
