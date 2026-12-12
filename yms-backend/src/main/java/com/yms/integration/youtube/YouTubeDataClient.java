package com.yms.integration.youtube;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Queries YouTube Data API v3 with one retry for transient failures. */
@Component
@Profile("!test")
public class YouTubeDataClient implements YouTubeClient {

    private static final URI VIDEOS_ENDPOINT = URI.create("https://youtube.googleapis.com/youtube/v3/videos");
    private static final Duration DEADLINE = Duration.ofSeconds(5);
    private static final Pattern VIDEO_ID = Pattern.compile("[A-Za-z0-9_-]{11}");
    private static final Set<String> QUOTA_REASONS = Set.of("quotaExceeded", "dailyLimitExceeded",
            "dailyLimitExceededUnreg", "rateLimitExceeded", "rateLimitExceededUnreg", "userRateLimitExceeded",
            "userRateLimitExceededUnreg", "servingLimitExceeded", "variableTermExpiredDailyExceeded",
            "variableTermLimitExceeded");

    private final ObjectMapper json;
    private final HttpClient http;
    private final URI endpoint;
    private final String apiKey;

    /** Creates the external adapter using the server's YouTube Data API key. */
    @Autowired
    public YouTubeDataClient(ObjectMapper json, @Value("${YOUTUBE_DATA_API_KEY:}") String apiKey) {
        this(json, HttpClient.newBuilder().connectTimeout(DEADLINE).build(), VIDEOS_ENDPOINT, apiKey);
    }

    YouTubeDataClient(ObjectMapper json, HttpClient http, URI endpoint, String apiKey) {
        this.json = json;
        this.http = http;
        this.endpoint = endpoint;
        this.apiKey = apiKey;
    }

    /** Requests the status part and rejects missing or non-public videos. */
    @Override
    public void requirePublicVideo(String videoId) {
        findPublicVideo(videoId, "status");
    }

    /** Requests status and statistics and preserves missing individual counts. */
    @Override
    public Metrics fetchMetrics(String videoId) {
        JsonNode statistics = findPublicVideo(videoId, "status,statistics").path("statistics");
        if (!statistics.isMissingNode() && !statistics.isObject()) {
            throw new ApiException(ApiErrorCode.YOUTUBE_UPSTREAM_ERROR);
        }
        return new Metrics(count(statistics.path("viewCount")), count(statistics.path("likeCount")),
                count(statistics.path("commentCount")));
    }

    private JsonNode findPublicVideo(String videoId, String parts) {
        if (videoId == null || !VIDEO_ID.matcher(videoId).matches()) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        if (apiKey.isBlank()) {
            throw new ApiException(ApiErrorCode.YOUTUBE_API_UNAVAILABLE);
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(endpoint + "?part=" + parts + "&id=" + videoId))
                .header("X-Goog-Api-Key", apiKey)
                .header("Accept", "application/json")
                .timeout(DEADLINE)
                .GET()
                .build();
        HttpResponse<String> response = send(request);
        if (isTransient(response)) {
            response = send(request);
        }
        if (isTransient(response)) {
            throw new ApiException(ApiErrorCode.YOUTUBE_API_UNAVAILABLE);
        }
        if (response.statusCode() == 429 || (response.statusCode() == 403 && hasReason(response.body(), QUOTA_REASONS))) {
            throw new ApiException(ApiErrorCode.YOUTUBE_QUOTA_EXCEEDED);
        }
        if (response.statusCode() == 404 && hasReason(response.body(), Set.of("videoNotFound"))) {
            throw new ApiException(ApiErrorCode.YOUTUBE_VIDEO_NOT_FOUND);
        }
        if (response.statusCode() != 200) {
            throw new ApiException(ApiErrorCode.YOUTUBE_UPSTREAM_ERROR);
        }

        JsonNode items = read(response.body()).path("items");
        if (!items.isArray()) {
            throw new ApiException(ApiErrorCode.YOUTUBE_UPSTREAM_ERROR);
        }
        if (items.isEmpty()) {
            throw new ApiException(ApiErrorCode.YOUTUBE_VIDEO_NOT_FOUND);
        }
        JsonNode item = items.get(0);
        if (items.size() != 1 || !videoId.equals(item.path("id").asText())) {
            throw new ApiException(ApiErrorCode.YOUTUBE_UPSTREAM_ERROR);
        }
        return switch (item.path("status").path("privacyStatus").asText()) {
            case "public" -> item;
            case "unlisted", "private" -> throw new ApiException(ApiErrorCode.YOUTUBE_VIDEO_NOT_FOUND);
            default -> throw new ApiException(ApiErrorCode.YOUTUBE_UPSTREAM_ERROR);
        };
    }

    private HttpResponse<String> send(HttpRequest request) {
        CompletableFuture<HttpResponse<String>> response = http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
        try {
            // The request timeout alone does not cover completion of the response body.
            return response.get(DEADLINE.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException | TimeoutException exception) {
            response.cancel(true);
            return null;
        } catch (InterruptedException exception) {
            response.cancel(true);
            Thread.currentThread().interrupt();
            throw new ApiException(ApiErrorCode.YOUTUBE_API_UNAVAILABLE);
        }
    }

    private boolean isTransient(HttpResponse<String> response) {
        return response == null || (response.statusCode() >= 500 && response.statusCode() < 600);
    }

    private boolean hasReason(String body, Set<String> reasons) {
        for (JsonNode error : read(body).path("error").path("errors")) {
            if (reasons.contains(error.path("reason").asText())) {
                return true;
            }
        }
        return false;
    }

    private JsonNode read(String body) {
        try {
            JsonNode response = json.readTree(body);
            if (response != null && response.isObject()) {
                return response;
            }
        } catch (JacksonException exception) {
            // An upstream payload must never appear in the public error or application logs.
        }
        throw new ApiException(ApiErrorCode.YOUTUBE_UPSTREAM_ERROR);
    }

    private Long count(JsonNode value) {
        if (value.isMissingNode() || value.isNull()) {
            return null;
        }
        try {
            if (value.isIntegralNumber() || value.isTextual()) {
                long count = Long.parseLong(value.asText());
                if (count >= 0) {
                    return count;
                }
            }
        } catch (NumberFormatException exception) {
            // The service stores only counts representable by the database column.
        }
        throw new ApiException(ApiErrorCode.YOUTUBE_UPSTREAM_ERROR);
    }
}
