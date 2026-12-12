package com.yms.video.dto;

import java.util.Set;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.validation.ApiInput;
import com.yms.youtube.dto.PublicationRequests;
import com.yms.youtube.dto.PublicationRequests.RegistrationValues;
import tools.jackson.databind.JsonNode;

/** 결과물 변경 입력의 JSON 타입, 필수값과 사용자 입력 범위를 검증합니다. */
public final class VideoRequests {
    private static final Set<String> TYPES = Set.of("LONG", "SHORTS");
    private static final Set<String> PRIMARY_REASONS = Set.of("MERGED", "CONNECTION_CORRECTION", "PERFORMANCE_ATTRIBUTION", "OTHER");

    private VideoRequests() {
    }

    /** 영상 결과물과 선택적인 첫 게시물 입력입니다. */
    public record Create(JsonNode title, JsonNode videoType, JsonNode initialPublication) {
        /** 게시 유무와 관계없이 콘텐츠부터 완전한 입력으로 검증합니다. */
        public CreateValues validated() {
            return new CreateValues(ApiInput.requiredText(title, 150), type(videoType),
                    PublicationRequests.initial(initialPublication));
        }
    }

    /** 검증된 새 영상 결과물과 선택적인 첫 공개 게시물입니다. */
    public record CreateValues(String title, String type, RegistrationValues publication) {
    }

    /** 명시된 제목 또는 유형만 수정하기 위한 요청입니다. */
    public record Edit(JsonNode title, JsonNode videoType, JsonNode expectedVersion) {
        /** 생략된 필드는 유지하되 명시적인 null은 거부합니다. */
        public EditValues validated() {
            if (title == null && videoType == null) {
                throw invalid();
            }
            return new EditValues(title == null ? null : ApiInput.requiredText(title, 150),
                    videoType == null ? null : type(videoType), version(expectedVersion));
        }
    }

    /** 검증된 부분 수정 값과 변경 전 버전입니다. */
    public record EditValues(String title, String type, long version) {
    }

    /** 삭제·연결·해제에서 최신 결과물을 확인하기 위한 요청입니다. */
    public record Version(JsonNode expectedVersion) {
        /** 음이 아닌 정수인 현재 버전을 반환합니다. */
        public long validated() {
            return version(expectedVersion);
        }
    }

    /** 연결된 프로젝트에 대표 역할을 넘기기 위한 요청입니다. */
    public record Primary(JsonNode primaryProjectId, JsonNode changeReasonType, JsonNode changeReason, JsonNode expectedVersion) {
        /** ID, 버전, 사유 분류와 선택 문자열을 검증합니다. */
        public PrimaryValues validated() {
            String reasonType = ApiInput.requiredText(changeReasonType, 30);
            if (!PRIMARY_REASONS.contains(reasonType)) {
                throw invalid();
            }
            return new PrimaryValues(positive(primaryProjectId), reasonType, ApiInput.optionalText(changeReason, 255),
                    version(expectedVersion));
        }
    }

    /** 검증된 대표 변경 및 감사 이력 입력입니다. */
    public record PrimaryValues(long projectId, String reasonType, String reason, long version) {
    }

    /** JSON 정수인 0 이상의 버전을 반환합니다. */
    public static long version(JsonNode value) {
        return integer(value, 0);
    }

    /** JSON 정수인 양수 식별자를 반환합니다. */
    public static long positive(JsonNode value) {
        return integer(value, 1);
    }

    /** 형변환 없는 양의 정수 쿼리 값을 반환합니다. */
    public static long positive(String value) {
        if (value == null || !value.matches("[0-9]+")) {
            throw invalid();
        }
        try {
            long parsed = Long.parseLong(value);
            if (parsed > 0) {
                return parsed;
            }
        } catch (NumberFormatException ignored) {
            // 경로에 지정할 수 없는 LONG 범위는 다른 형식 오류와 동일하게 처리합니다.
        }
        throw invalid();
    }

    private static long integer(JsonNode value, long minimum) {
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < minimum) {
            throw invalid();
        }
        return value.longValue();
    }

    private static String type(JsonNode node) {
        String value = ApiInput.requiredText(node, 10);
        if (!TYPES.contains(value)) {
            throw invalid();
        }
        return value;
    }

    private static ApiException invalid() {
        return new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
    }
}
