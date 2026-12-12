package com.yms.integration.youtube;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import tools.jackson.databind.json.JsonMapper;

class YouTubeDataClientTest {

    private static final String VIDEO_ID = "aBcdEF_01-2";
    private static final String PUBLIC = """
            {"items":[{"id":"aBcdEF_01-2","status":{"privacyStatus":"public"},
            "statistics":{"viewCount":"20","commentCount":"0"}}]}
            """;
    private final HttpClient transport = mock(HttpClient.class);
    private final YouTubeDataClient client = new YouTubeDataClient(JsonMapper.builder().build(), transport,
            URI.create("https://provider.example/videos"), "test-key");

    @Test
    void retriesTransientNetworkFailureOnceAndPreservesMissingMetrics() {
        when(transport.sendAsync(any(), ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenReturn(CompletableFuture.failedFuture(new java.io.IOException("test transport")))
                .thenReturn(response(200, PUBLIC));

        assertThat(client.fetchMetrics(VIDEO_ID)).isEqualTo(new YouTubeClient.Metrics(20L, null, 0L));
        ArgumentCaptor<HttpRequest> request = ArgumentCaptor.forClass(HttpRequest.class);
        verify(transport, times(2)).sendAsync(request.capture(), ArgumentMatchers.<HttpResponse.BodyHandler<String>>any());
        assertThat(request.getValue().uri().getQuery()).isEqualTo("part=status,statistics&id=" + VIDEO_ID);
        assertThat(request.getValue().headers().firstValue("X-Goog-Api-Key")).contains("test-key");
    }

    @Test
    void doesNotRetryQuotaErrors() {
        CompletableFuture<HttpResponse<String>> quota = response(403,
                "{\"error\":{\"errors\":[{\"reason\":\"quotaExceeded\"}]}}");
        when(transport.sendAsync(any(), ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenReturn(quota);

        assertError(ApiErrorCode.YOUTUBE_QUOTA_EXCEEDED);
        verify(transport).sendAsync(any(), ArgumentMatchers.<HttpResponse.BodyHandler<String>>any());
    }

    @Test
    void distinguishesUnavailableVideosAndInvalidReplies() {
        CompletableFuture<HttpResponse<String>> unlisted = response(200, PUBLIC.replace("public", "unlisted"));
        CompletableFuture<HttpResponse<String>> invalid = response(200, PUBLIC.replace("public", "unexpected"));
        when(transport.sendAsync(any(), ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenReturn(unlisted).thenReturn(invalid);

        assertError(ApiErrorCode.YOUTUBE_VIDEO_NOT_FOUND);
        assertError(ApiErrorCode.YOUTUBE_UPSTREAM_ERROR);
        verify(transport, times(2)).sendAsync(any(), ArgumentMatchers.<HttpResponse.BodyHandler<String>>any());
    }

    private void assertError(ApiErrorCode code) {
        assertThatThrownBy(() -> client.requirePublicVideo(VIDEO_ID)).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.code()).isEqualTo(code));
    }

    private static CompletableFuture<HttpResponse<String>> response(int status, String json) {
        @SuppressWarnings("unchecked")
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(json);
        return CompletableFuture.completedFuture(response);
    }
}
