package com.yms.project.dto;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.validation.ApiInput;
import com.yms.project.entity.VideoProject.Details;
import tools.jackson.databind.JsonNode;

/** 프로젝트 생성과 변경에서 생략·null·JSON 타입을 구분합니다. */
public final class ProjectRequests {
    private static final Set<String> VIDEO_TYPES = Set.of("LONG", "SHORTS");
    private static final Set<String> CREATE_STATUS = Set.of("PLANNING", "EDITING");
    private static final Set<String> STATUSES = Set.of("PLANNING", "EDITING", "REVIEW", "UPLOADED", "CANCELLED");

    private ProjectRequests() {
    }

    /** 프로젝트와 최초 편집 설정을 생성하는 DTO입니다. */
    public record Create(JsonNode title, JsonNode content, JsonNode channelId, JsonNode projectGroupId,
                         JsonNode defaultVideoType, JsonNode status, JsonNode dueDate, JsonNode plannedUploadDate) {
        /** 초기 상태와 일정에 적용되는 제약을 검증해 저장할 값을 반환합니다. */
        public Details details() {
            return validateDates(new Details(ApiInput.requiredText(title, 150), ApiInput.optionalText(content, 2000),
                    positive(channelId), optionalId(projectGroupId), option(defaultVideoType, VIDEO_TYPES),
                    status == null ? "PLANNING" : option(status, CREATE_STATUS), date(dueDate), date(plannedUploadDate)));
        }
    }

    /** 프로젝트의 부분 변경과 동시 수정 확인 값을 받습니다. */
    public record Update(JsonNode expectedVersion, JsonNode title, JsonNode content, JsonNode channelId,
                         JsonNode projectGroupId, JsonNode defaultVideoType, JsonNode status, JsonNode dueDate,
                         JsonNode plannedUploadDate) {
        /** 새 그룹을 지정했으면 양의 정수 객체 식별자를 반환합니다. */
        public Long requestedGroup() {
            return optionalId(projectGroupId);
        }

        /** 새 채널을 지정했으면 양의 정수 객체 식별자를 반환합니다. */
        public Long requestedChannel() {
            return channelId == null ? null : positive(channelId);
        }

        /** 생략한 필드는 기존 값으로 채우고 최종 일정 조합을 검증합니다. */
        public Details apply(Details original) {
            return validateDates(new Details(title == null ? original.title() : ApiInput.requiredText(title, 150),
                    content == null ? original.content() : ApiInput.optionalText(content, 2000),
                    channelId == null ? original.channelId() : positive(channelId),
                    projectGroupId == null ? original.projectGroupId() : requestedGroup(),
                    defaultVideoType == null ? original.videoType() : option(defaultVideoType, VIDEO_TYPES),
                    status == null ? original.status() : option(status, STATUSES),
                    dueDate == null ? original.dueDate() : date(dueDate),
                    plannedUploadDate == null ? original.plannedUploadDate() : date(plannedUploadDate)));
        }
    }

    /** 보관 요청에 필요한 기대 버전을 받습니다. */
    public record Version(JsonNode expectedVersion) {
    }

    /** 논리 삭제 요청의 기대 버전과 선택적인 대표 재지정 목록을 받습니다. */
    public record Delete(JsonNode expectedVersion, JsonNode primaryProjectReassignments) {
        /** 각 콘텐츠를 한 번만 지정했는지 검증해 연결할 새 대표를 반환합니다. */
        public Map<Long, Long> assignments() {
            if (primaryProjectReassignments == null) {
                return Map.of();
            }
            if (!primaryProjectReassignments.isArray()) {
                throw invalid();
            }
            Map<Long, Long> result = new LinkedHashMap<>();
            for (JsonNode item : primaryProjectReassignments) {
                if (!item.isObject()) {
                    throw invalid();
                }
                long contentId = positive(item.get("videoContentId"));
                long target = positive(item.get("newPrimaryProjectId"));
                if (result.putIfAbsent(contentId, target) != null) {
                    throw invalid();
                }
            }
            return result;
        }
    }

    /** 기대 버전은 JSON 정수이며 0 이상이어야 합니다. */
    public static long version(JsonNode value) {
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 0) {
            throw invalid();
        }
        return value.longValue();
    }

    private static long positive(JsonNode value) {
        long result = version(value);
        if (result == 0) {
            throw invalid();
        }
        return result;
    }

    private static Long optionalId(JsonNode value) {
        return value == null || value.isNull() ? null : positive(value);
    }

    private static String option(JsonNode value, Set<String> allowed) {
        if (value == null || !value.isString() || !allowed.contains(value.stringValue())) {
            throw invalid();
        }
        return value.stringValue();
    }

    private static LocalDate date(JsonNode value) {
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isString() || !value.stringValue().matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
            throw invalid();
        }
        try {
            return LocalDate.parse(value.stringValue());
        } catch (DateTimeParseException invalidDate) {
            throw invalid();
        }
    }

    private static Details validateDates(Details details) {
        if (details.dueDate() != null && details.plannedUploadDate() != null
                && details.dueDate().isAfter(details.plannedUploadDate())) {
            throw invalid();
        }
        return details;
    }

    private static ApiException invalid() {
        return new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
    }
}
