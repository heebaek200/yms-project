package com.yms.analytics.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.Set;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;

/** 프로젝트·그룹 재무 분석 필터와 양 끝을 포함하는 서울 달력 날짜 범위입니다. */
public record AnalyticsFilter(String scopeType, LocalDate startDate, LocalDate endDate, Long channelId,
        Long projectGroupId, Long projectId, String projectStatus) {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Set<String> SCOPES = Set.of("PROJECT", "PROJECT_GROUP");
    private static final Set<String> STATUSES = Set.of("PLANNING", "EDITING", "REVIEW", "UPLOADED", "CANCELLED");

    /** 인가가 완료된 뒤 검증할 원본 쿼리 스트링입니다. */
    public record Input(String scopeType, String startDate, String endDate, String channelId, String projectGroupId,
            String projectId, String projectStatus) {
        /** JSON 필드가 아닌 실제 URL 매개변수의 형식을 검증합니다. */
        public AnalyticsFilter validated() {
            return parse(scopeType, startDate, endDate, channelId, projectGroupId, projectId, projectStatus);
        }
    }

    /** 쿼리의 형식과 기간의 양 끝 순서를 분석 오류 코드로 검증합니다. */
    private static AnalyticsFilter parse(String scopeType, String startDate, String endDate, String channelId,
            String projectGroupId, String projectId, String projectStatus) {
        if (scopeType == null || !SCOPES.contains(scopeType) || projectStatus != null && !STATUSES.contains(projectStatus)) {
            throw invalidOption();
        }
        LocalDate start = date(startDate);
        LocalDate end = date(endDate);
        if (start != null && end != null && end.isBefore(start)) {
            throw new ApiException(ApiErrorCode.INVALID_DATE_RANGE);
        }
        return new AnalyticsFilter(scopeType, start, end, id(channelId), id(projectGroupId), id(projectId), projectStatus);
    }

    /** 특정 프로젝트 조건이 빈 그룹을 가려야 하는지 판단합니다. */
    public boolean hasProjectSelector() {
        return channelId != null || projectId != null || projectStatus != null;
    }

    /** 작업 완료가 포함되기 시작하는 서울 자정을 UTC 순간으로 반환합니다. */
    public Instant completedFrom() {
        return startDate == null ? null : startDate.atStartOfDay(SEOUL).toInstant();
    }

    /** 종료일 다음 날 서울 자정은 작업 완료 조회에서 제외합니다. */
    public Instant completedBefore() {
        return endDate == null ? null : endDate.plusDays(1).atStartOfDay(SEOUL).toInstant();
    }

    private static Long id(String value) {
        if (value == null) {
            return null;
        }
        if (!value.matches("[0-9]+")) {
            throw invalidOption();
        }
        try {
            long id = Long.parseLong(value);
            if (id > 0) {
                return id;
            }
        } catch (NumberFormatException ignored) {
            // 식별자는 데이터베이스의 양의 BIGINT 범위 안에 있어야 합니다.
        }
        throw invalidOption();
    }

    private static LocalDate date(String value) {
        if (value == null) {
            return null;
        }
        if (value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
            try {
                LocalDate date = LocalDate.parse(value);
                if (date.getYear() > 0) {
                    return date;
                }
            } catch (DateTimeParseException ignored) {
                // 실제 달력에 없는 날짜는 기간 오류로 응답합니다.
            }
        }
        throw new ApiException(ApiErrorCode.INVALID_DATE_RANGE);
    }

    private static ApiException invalidOption() {
        return new ApiException(ApiErrorCode.INVALID_FILTER_OPTION);
    }
}
