package com.yms.youtube.dto;

import java.time.Instant;
import java.util.List;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.youtube.dto.PublicationRequests.Edit;
import com.yms.youtube.dto.PublicationRequests.EditValues;
import com.yms.youtube.dto.PublicationRequests.Lifecycle;
import com.yms.youtube.dto.PublicationRequests.LifecycleValues;
import com.yms.youtube.dto.PublicationRequests.Registration;
import com.yms.youtube.dto.PublicationRequests.RegistrationValues;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PublicationRequestsTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String VIDEO_ID = "AbC_dEf-012";

    @Test
    void supportedWatchShortsAndShortLinksPreserveTheCaseSensitiveId() {
        for (String input : List.of("  " + VIDEO_ID + "  ",
                "https://www.youtube.com/watch?t=30&v=" + VIDEO_ID + "#ref",
                "https://m.youtube.com/shorts/" + VIDEO_ID + "?feature=share",
                "https://music.youtube.com/watch?v=" + VIDEO_ID,
                "http://youtu.be/" + VIDEO_ID + "?si=share")) {
            assertThat(registration(input).videoId()).as(input).isEqualTo(VIDEO_ID);
        }
    }

    @Test
    void rejectsLookalikeHostsUnsupportedSchemesAndAmbiguousVideoIds() {
        for (String input : List.of("https://youtube.com.example/watch?v=" + VIDEO_ID,
                "https://youtube.com@example.org/watch?v=" + VIDEO_ID,
                "ftp://youtube.com/watch?v=" + VIDEO_ID,
                "https://youtube.com/watch?v=" + VIDEO_ID + "&v=Qbc_dEf-012",
                "https://youtu.be/" + VIDEO_ID + "/other",
                "https://youtube.com/watch?v=AbC%2FdEf-012",
                "https://youtube.com/watch?list=SomePlaylist",
                "https://youtu.be/AbC_dEf-01")) {
            assertThatThrownBy(() -> registration(input)).as(input).isInstanceOfSatisfying(ApiException.class,
                    failure -> assertThat(failure.code()).isEqualTo(ApiErrorCode.INVALID_YOUTUBE_VIDEO));
        }
    }

    @Test
    void requiresARealIdAndVersionTogetherToConfirmReplacement() {
        RegistrationValues confirmed = JSON.readValue("""
                {"youtubeVideo":"AbC_dEf-012","supersedesPublicationId":11,"supersedesPublicationVersion":0}
                """, Registration.class).validated();
        assertThat(confirmed.replacement()).isEqualTo(new PublicationRequests.Replacement(11, 0));
        for (String fields : List.of("\"supersedesPublicationId\":11", "\"supersedesPublicationVersion\":0",
                "\"supersedesPublicationId\":0,\"supersedesPublicationVersion\":0",
                "\"supersedesPublicationId\":11,\"supersedesPublicationVersion\":\"0\"")) {
            String body = "{\"youtubeVideo\":\"" + VIDEO_ID + "\"," + fields + "}";
            assertThatThrownBy(() -> JSON.readValue(body, Registration.class).validated()).as(fields)
                    .isInstanceOfSatisfying(ApiException.class,
                            failure -> assertThat(failure.code()).isEqualTo(ApiErrorCode.INVALID_INPUT_VALUE));
        }
    }

    @Test
    void publicationEditDistinguishesOmittedPublishedAtFromAnExplicitClear() {
        EditValues omitted = JSON.readValue("{\"expectedVersion\":7}", Edit.class).validated();
        EditValues cleared = JSON.readValue("{\"expectedVersion\":7,\"publishedAt\":null}", Edit.class).validated();
        assertThat(omitted.changesPublishedAt()).isFalse();
        assertThat(cleared.changesPublishedAt()).isTrue();
        assertThat(cleared.publishedAt()).isNull();
        assertThatThrownBy(() -> JSON.readValue("{\"channelId\":null,\"expectedVersion\":7}", Edit.class).validated())
                .isInstanceOfSatisfying(ApiException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ApiErrorCode.INVALID_INPUT_VALUE));
    }

    @Test
    void actualPublicationTimeRequiresAnOffsetAndAnExistingCalendarDate() {
        EditValues dated = metadataAt("2026-01-01T02:03:04+09:00");
        assertThat(dated.publishedAt()).isEqualTo(Instant.parse("2025-12-31T17:03:04Z"));
        for (String dateTime : List.of("2026-01-01T02:03:04", "2026-02-29T02:03:04+09:00",
                "0999-01-01T02:03:04Z", "+10000-01-01T02:03:04Z")) {
            assertThatThrownBy(() -> metadataAt(dateTime)).as(dateTime).isInstanceOfSatisfying(ApiException.class,
                    failure -> assertThat(failure.code()).isEqualTo(ApiErrorCode.INVALID_INPUT_VALUE));
        }
    }

    @Test
    void onlyTheServerCanSupersedeAndRemovalRequiresAnAllowedReason() {
        LifecycleValues removal = JSON.readValue("""
                {"lifecycleStatus":"REMOVED","removalReason":"INCORRECT","changeReason":"  잘못 연결함  ","expectedVersion":0}
                """, Lifecycle.class).validated();
        assertThat(removal.restores()).isFalse();
        assertThat(removal.removalReason()).isEqualTo("INCORRECT");
        assertThat(removal.reason()).isEqualTo("잘못 연결함");
        assertThatThrownBy(() -> JSON.readValue("""
                {"lifecycleStatus":"REMOVED","expectedVersion":0}
                """, Lifecycle.class).validated()).isInstanceOfSatisfying(ApiException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ApiErrorCode.INVALID_REMOVAL_REASON));
        for (String body : List.of("""
                {"lifecycleStatus":"SUPERSEDED","expectedVersion":0}
                """, """
                {"lifecycleStatus":"CURRENT","removalReason":"INCORRECT","expectedVersion":0}
                """)) {
            assertThatThrownBy(() -> JSON.readValue(body, Lifecycle.class).validated()).isInstanceOfSatisfying(ApiException.class,
                    failure -> assertThat(failure.code()).isEqualTo(ApiErrorCode.INVALID_INPUT_VALUE));
        }
    }

    private static RegistrationValues registration(String video) {
        return JSON.readValue("""
                {"youtubeVideo":"%s"}
                """.formatted(video), Registration.class).validated();
    }

    private static EditValues metadataAt(String dateTime) {
        return JSON.readValue("""
                {"publishedAt":"%s","expectedVersion":0}
                """.formatted(dateTime), Edit.class).validated();
    }
}
