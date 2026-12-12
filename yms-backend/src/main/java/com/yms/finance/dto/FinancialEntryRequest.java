package com.yms.finance.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Set;
import java.util.regex.Pattern;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.validation.ApiInput;
import com.yms.finance.entity.FinancialEntryValues;
import tools.jackson.databind.JsonNode;

/** 비용·수익이 동일하게 사용하는 귀속, 금액, 발생일 검증을 제공한다. */
public final class FinancialEntryRequest {
    private static final Set<String> SCOPES = Set.of("WORKSPACE", "CHANNEL", "PROJECT_GROUP", "PROJECT");
    private static final Set<String> STATUSES = Set.of("ACTIVE", "VOIDED", "ALL");
    private static final Pattern MONEY = Pattern.compile("[0-9]+(?:\\.[0-9]{1,2})?");
    private static final Pattern DATE = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("9999999999999.99");

    private FinancialEntryRequest() {
    }

    /** 등록과 수정의 공통 JSON 필드를 검증하고 빈 선택값을 null로 통일한다. */
    public static FinancialEntryValues values(JsonNode body, String typeField, Set<String> types) {
        String scope = requiredCode(body.get("scopeType"), SCOPES);
        Long channel = id(body.get("channelId"));
        Long group = id(body.get("projectGroupId"));
        Long project = id(body.get("projectId"));
        if (("CHANNEL".equals(scope) != (channel != null)) || ("PROJECT_GROUP".equals(scope) != (group != null))
                || ("PROJECT".equals(scope) != (project != null))) {
            throw invalid();
        }
        JsonNode amount = body.get("amount");
        if (amount == null || !amount.isString() || !MONEY.matcher(amount.stringValue()).matches()) {
            throw invalid();
        }
        BigDecimal number = new BigDecimal(amount.stringValue());
        if (number.compareTo(MAX_AMOUNT) > 0) {
            throw invalid();
        }
        LocalDate occurredOn = parseDate(requiredCode(body.get("occurredOn"), null));
        return new FinancialEntryValues(scope, channel, group, project, requiredCode(body.get(typeField), types),
                number.setScale(2), occurredOn, ApiInput.optionalText(body.get("memo"), 500));
    }

    /** 수정과 무효화에서 버전 필드를 음이 아닌 JSON 정수로 요구한다. */
    public static long requiredVersion(JsonNode body) {
        return integer(body.get("expectedVersion"), 0);
    }

    private static Long id(JsonNode value) {
        return value == null || value.isNull() ? null : integer(value, 1);
    }

    private static long integer(JsonNode value, long minimum) {
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < minimum) {
            throw invalid();
        }
        return value.longValue();
    }

    private static String requiredCode(JsonNode value, Set<String> allowed) {
        if (value == null || !value.isString()) {
            throw invalid();
        }
        String result = value.stringValue();
        if (allowed != null && !allowed.contains(result)) {
            throw invalid();
        }
        return result;
    }

    private static LocalDate parseDate(String value) {
        if (value == null) {
            return null;
        }
        if (!DATE.matcher(value).matches() || value.startsWith("0000")) {
            throw invalid();
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException exception) {
            throw invalid();
        }
    }

    private static ApiException invalid() {
        return new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
    }

    /** 목록의 날짜·직접 귀속·상태 필터와 요청 페이지를 정규화한다. */
    public record Filter(LocalDate startDate, LocalDate endDate, String type, String scope, Long channelId,
            Long projectGroupId, Long projectId, String status, long page, int size) {

        /** 범위, 코드를 검증한 후 생략된 상태와 페이지의 기본값을 적용한다. */
        public static Filter of(String start, String end, String type, Set<String> types, String scope,
                Long channel, Long group, Long project, String status, Long page, Integer size) {
            LocalDate startDate = parseDate(start);
            LocalDate endDate = parseDate(end);
            if ((startDate != null && endDate != null && startDate.isAfter(endDate))
                    || (type != null && !types.contains(type)) || (scope != null && !SCOPES.contains(scope))
                    || (status != null && !STATUSES.contains(status))) {
                throw invalid();
            }
            String statusFilter = "ALL".equals(status) ? null : (status == null ? "ACTIVE" : status);
            return new Filter(startDate, endDate, type, scope, channel, group, project, statusFilter,
                    page == null ? 1 : Math.max(1, page), size == null ? 20 : size);
        }
    }
}
