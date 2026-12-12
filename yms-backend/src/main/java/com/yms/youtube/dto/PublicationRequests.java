package com.yms.youtube.dto;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.validation.ApiInput;
import com.yms.video.dto.VideoRequests;
import tools.jackson.databind.JsonNode;

/** YouTube 게시물 변경 입력의 형식과 대체 확인 계약을 검증합니다. */
public final class PublicationRequests {
    private static final Pattern YOUTUBE_ID = Pattern.compile("[A-Za-z0-9_-]{11}");
    private static final Set<String> HOSTS = Set.of("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com");
    private static final Set<String> REMOVAL_REASONS = Set.of("UNAVAILABLE", "INCORRECT");

    private PublicationRequests() {
    }

    /** 콘텐츠 최초 생성에 포함된 게시 요청은 선택적이며 대체값을 받지 않습니다. */
    public static RegistrationValues initial(JsonNode value) {
        if (unset(value)) {
            return null;
        }
        if (!value.isObject()) {
            throw invalid();
        }
        return new RegistrationValues(optionalId(value.get("channelId")), videoId(value.get("youtubeVideo")),
                publishedAt(value.get("publishedAt")), null);
    }

    /** 기존 영상 결과물의 공개 YouTube 게시물을 등록하는 요청입니다. */
    public record Registration(JsonNode channelId, JsonNode youtubeVideo, JsonNode publishedAt,
            JsonNode supersedesPublicationId, JsonNode supersedesPublicationVersion) {
        /** 정규화된 YouTube ID와 선택 채널, 대체 확인 정보를 반환합니다. */
        public RegistrationValues validated() {
            return new RegistrationValues(optionalId(channelId), videoId(youtubeVideo),
                    PublicationRequests.publishedAt(publishedAt),
                    replacement(supersedesPublicationId, supersedesPublicationVersion));
        }
    }

    /** 실제 게시에 사용할 입력으로 변환된 값입니다. */
    public record RegistrationValues(Long channelId, String videoId, Instant publishedAt, Replacement replacement) {
    }

    /** 게시 채널과 오프셋을 포함한 실제 게시 일시의 부분 수정 입력입니다. */
    public record Edit(JsonNode channelId, JsonNode publishedAt, JsonNode expectedVersion,
            JsonNode replaceCurrentPublicationId, JsonNode replaceCurrentPublicationVersion) {
        /** 생략과 명시적인 null을 나누어 현재 게시 일시의 초기화를 지원합니다. */
        public EditValues validated() {
            return new EditValues(channelId == null ? null : VideoRequests.positive(channelId), publishedAt != null,
                    PublicationRequests.publishedAt(publishedAt), VideoRequests.version(expectedVersion),
                    replacement(replaceCurrentPublicationId, replaceCurrentPublicationVersion));
        }
    }

    /** 검증된 게시물의 일반 정보 변경입니다. */
    public record EditValues(Long channelId, boolean changesPublishedAt, Instant publishedAt, long version,
            Replacement replacement) {
    }

    /** 게시를 종료하거나 종료·대체 게시물을 복원하는 요청입니다. */
    public record Lifecycle(JsonNode lifecycleStatus, JsonNode removalReason, JsonNode changeReason, JsonNode expectedVersion,
            JsonNode replaceCurrentPublicationId, JsonNode replaceCurrentPublicationVersion) {
        /** 복원·종료 구분과 상태별 종료 사유, 사용자 이력 입력을 검증합니다. */
        public LifecycleValues validated() {
            String status = ApiInput.requiredText(lifecycleStatus, 20);
            String removal = null;
            if ("REMOVED".equals(status)) {
                if (unset(removalReason) || !removalReason.isString()
                        || !REMOVAL_REASONS.contains(removalReason.stringValue())) {
                    throw new ApiException(ApiErrorCode.INVALID_REMOVAL_REASON);
                }
                removal = removalReason.stringValue();
            } else if (!"CURRENT".equals(status) || !unset(removalReason)) {
                throw invalid();
            }
            return new LifecycleValues("CURRENT".equals(status), removal, ApiInput.optionalText(changeReason, 255),
                    VideoRequests.version(expectedVersion), replacement(replaceCurrentPublicationId, replaceCurrentPublicationVersion));
        }
    }

    /** 정규화된 게시 생명주기 변경 입력입니다. */
    public record LifecycleValues(boolean restores, String removalReason, String reason, long version, Replacement replacement) {
    }

    /** 교체 대상 CURRENT 게시물의 ID와 확인한 버전입니다. */
    public record Replacement(long id, long version) {
    }

    private static Replacement replacement(JsonNode id, JsonNode version) {
        return unset(id) && unset(version) ? null : new Replacement(VideoRequests.positive(id), VideoRequests.version(version));
    }

    private static Long optionalId(JsonNode value) {
        return unset(value) ? null : VideoRequests.positive(value);
    }

    private static Instant publishedAt(JsonNode value) {
        if (unset(value)) {
            return null;
        }
        if (!value.isString()) {
            throw invalid();
        }
        try {
            OffsetDateTime parsed = OffsetDateTime.parse(value.stringValue());
            Instant instant = parsed.toInstant();
            int utcYear = instant.atOffset(java.time.ZoneOffset.UTC).getYear();
            if (utcYear >= 1000 && utcYear <= 9999) {
                return instant.truncatedTo(ChronoUnit.SECONDS);
            }
        } catch (DateTimeParseException ignored) {
            // MySQL DATETIME에 저장할 수 있는 오프셋 포함 일시만 허용합니다.
        }
        throw invalid();
    }

    private static String videoId(JsonNode value) {
        if (unset(value) || !value.isString()) {
            throw new ApiException(ApiErrorCode.INVALID_YOUTUBE_VIDEO);
        }
        String text = value.stringValue().trim();
        if (YOUTUBE_ID.matcher(text).matches()) {
            return text;
        }
        try {
            String id = videoId(URI.create(text));
            if (id != null && YOUTUBE_ID.matcher(id).matches()) {
                return id;
            }
        } catch (IllegalArgumentException ignored) {
            // 비정상 URI와 허용하지 않는 ID의 응답 오류를 통일합니다.
        }
        throw new ApiException(ApiErrorCode.INVALID_YOUTUBE_VIDEO);
    }

    private static String videoId(URI uri) {
        String host = uri.getHost();
        if (host == null || uri.getUserInfo() != null
                || !("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))) {
            return null;
        }
        host = host.toLowerCase(Locale.ROOT);
        String path = uri.getPath();
        if ("youtu.be".equals(host) && path.startsWith("/")) {
            return path.substring(1);
        }
        if (!HOSTS.contains(host)) {
            return null;
        }
        if (path.startsWith("/shorts/")) {
            return path.substring("/shorts/".length());
        }
        if ("/watch".equals(path) && uri.getRawQuery() != null) {
            String id = null;
            for (String parameter : uri.getRawQuery().split("&")) {
                if (parameter.startsWith("v=")) {
                    if (id != null) {
                        return null;
                    }
                    id = URLDecoder.decode(parameter.substring(2), StandardCharsets.UTF_8);
                }
            }
            return id;
        }
        return null;
    }

    private static boolean unset(JsonNode value) {
        return value == null || value.isNull();
    }

    private static ApiException invalid() {
        return new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
    }
}
