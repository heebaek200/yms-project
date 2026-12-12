package com.yms.youtube.entity;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class VideoPerformanceTest {
    private static final Instant NOW = Instant.parse("2026-12-12T00:00:00Z");

    @Test
    void aFirstFailureLeavesMetricsMissingAndRecoveryDistinguishesZeroFromMissing() {
        VideoPerformance performance = new VideoPerformance(4);
        performance.recordError(NOW, "공개 영상을 찾을 수 없습니다.", NOW.minus(Duration.ofDays(30)));
        assertThat(performance.getSyncStatus()).isEqualTo("ERROR");
        assertThat(performance.getLastAttemptedAt()).isEqualTo(NOW);
        assertThat(performance.getLastSuccessAt()).isNull();
        assertThat(performance.getViewCount()).isNull();

        Instant retry = NOW.plusSeconds(10);
        performance.recordSuccess(0L, null, 2L, retry, retry.plusSeconds(2));
        assertThat(performance.getSyncStatus()).isEqualTo("SUCCESS");
        assertThat(performance.getViewCount()).isZero();
        assertThat(performance.getLikeCount()).isNull();
        assertThat(performance.getCommentCount()).isEqualTo(2L);
        assertThat(performance.getLastAttemptedAt()).isEqualTo(retry);
        assertThat(performance.getLastSuccessAt()).isEqualTo(retry.plusSeconds(2));
        assertThat(performance.getLastErrorMessage()).isNull();
    }

    @Test
    void aFailedRefreshErasesOldMetricsAtTheExactRetentionBoundaryOnly() {
        Instant cutoff = NOW.minus(Duration.ofDays(30));
        VideoPerformance expired = new VideoPerformance(4);
        expired.recordSuccess(12L, 4L, 3L, cutoff.minusSeconds(1), cutoff);
        VideoPerformance retained = new VideoPerformance(5);
        retained.recordSuccess(12L, 4L, 3L, cutoff, cutoff.plusSeconds(1));

        expired.recordError(NOW, "일시 장애", cutoff);
        retained.recordError(NOW, "일시 장애", cutoff);

        assertThat(expired.getViewCount()).isNull();
        assertThat(expired.getLikeCount()).isNull();
        assertThat(expired.getCommentCount()).isNull();
        assertThat(expired.getLastSuccessAt()).isNull();
        assertThat(expired.getSyncStatus()).isEqualTo("ERROR");
        assertThat(expired.getLastAttemptedAt()).isEqualTo(NOW);
        assertThat(expired.getLastErrorMessage()).isEqualTo("일시 장애");
        assertThat(retained.getViewCount()).isEqualTo(12L);
        assertThat(retained.getLikeCount()).isEqualTo(4L);
        assertThat(retained.getCommentCount()).isEqualTo(3L);
        assertThat(retained.getLastSuccessAt()).isEqualTo(cutoff.plusSeconds(1));
        assertThat(retained.getSyncStatus()).isEqualTo("ERROR");
    }
}
