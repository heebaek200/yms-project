package com.yms.settlement.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.Set;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import tools.jackson.databind.JsonNode;

/** 정산의 겹침 조건 및 아시아/서울 완료일 검색 범위를 정의한다. */
public record SettlementFilter(DateRange range, Long workerMemberId, String status, long page, int size) {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Set<String> STATUSES = Set.of("DRAFT", "CONFIRMED", "PAID");

    /** 날짜의 양 끝점을 포함하여 검색하며 페이지 기본값을 적용한다. */
    public static SettlementFilter parse(String start, String end, String workerId, String status,
            String page, String size) {
        if (status != null && !STATUSES.contains(status)) {
            throw inputError();
        }
        long selectedPage = page == null ? 1 : Math.max(1, integer(page));
        long selectedSize = size == null ? 20 : positive(size);
        if (selectedSize > 100) {
            throw inputError();
        }
        return new SettlementFilter(DateRange.parse(start, end, false), workerId == null ? null : positive(workerId),
                status, selectedPage, (int) selectedSize);
    }

    /** 현재 작업자의 멤버십 ID로 다른 작업자 조건을 덮어쓴다. */
    public SettlementFilter forWorker(long workerId) {
        return new SettlementFilter(range, workerId, status, page, size);
    }

    /** 실제 요청 본문에 양의 정수가 들어 있는지 검사한다. */
    public static long positive(JsonNode node) {
        if (node == null || !node.isIntegralNumber() || !node.canConvertToLong() || node.longValue() < 1) {
            throw inputError();
        }
        return node.longValue();
    }

    /** 쿼리의 멤버십 식별자 또는 페이지에 양의 정수만 허용한다. */
    public static long positive(String input) {
        long number = integer(input);
        if (number < 1) {
            throw inputError();
        }
        return number;
    }

    private static long integer(String input) {
        if (input == null || !input.matches("-?[0-9]+")) {
            throw inputError();
        }
        try {
            return Long.parseLong(input);
        } catch (NumberFormatException exception) {
            throw inputError();
        }
    }

    /** 서울 달력 날짜와 DB에서 조회할 배타적 종료 시각을 계산한다. */
    public record DateRange(LocalDate start, LocalDate end) {
        /** 달력 형식이나 순서가 맞지 않는 기간을 거부한다. */
        public static DateRange parse(String start, String end, boolean required) {
            if (required && (start == null || end == null)) {
                throw invalidPeriod();
            }
            LocalDate from = parseDate(start);
            LocalDate until = parseDate(end);
            if (from != null && until != null && until.isBefore(from)) {
                throw invalidPeriod();
            }
            return new DateRange(from, until);
        }

        /** 생성 요청은 두 날짜를 문자열로 제출해야 한다. */
        public static DateRange required(JsonNode start, JsonNode end) {
            if (start == null || end == null || !start.isString() || !end.isString()) {
                throw invalidPeriod();
            }
            return parse(start.stringValue(), end.stringValue(), true);
        }

        /** 시작일의 서울 자정을 포함한다. */
        public Instant startsAt() {
            return start.atStartOfDay(SEOUL).toInstant();
        }

        /** 종료일 다음 서울 자정을 검색에서 제외한다. */
        public Instant endsBefore() {
            return end.plusDays(1).atStartOfDay(SEOUL).toInstant();
        }

        private static LocalDate parseDate(String date) {
            if (date == null) {
                return null;
            }
            if (!date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
                throw invalidPeriod();
            }
            try {
                LocalDate parsed = LocalDate.parse(date);
                if (parsed.getYear() > 0) {
                    return parsed;
                }
            } catch (DateTimeParseException exception) {
                throw invalidPeriod();
            }
            throw invalidPeriod();
        }
    }

    private static ApiException inputError() {
        return new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
    }

    private static ApiException invalidPeriod() {
        return new ApiException(ApiErrorCode.INVALID_SETTLEMENT_PERIOD);
    }
}
