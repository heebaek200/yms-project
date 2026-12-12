package com.yms.dashboard.dto;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Set;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.user.entity.UserRoleName;

/** 제작팀 일정의 기간과 서로 독립적인 업무 필터를 정의한다. */
public record ScheduleCriteria(LocalDate startDate, LocalDate endDate, String status, UserRoleName role,
                               boolean mineOnly, Long channelId, String keyword) {
    private static final Set<String> PROJECT_STATUSES = Set.of("ALL", "PLANNING", "EDITING", "REVIEW", "UPLOADED",
            "CANCELLED");

    /** 두 달력 날짜와 선택 조건을 검사해 일정 조회 기준을 만든다. */
    public static ScheduleCriteria parse(String start, String end, String status, String role, String mineOnly,
            String channelId, String keyword) {
        LocalDate startDate = date(start);
        LocalDate endDate = date(end);
        if (endDate.isBefore(startDate)) {
            throw invalidRange();
        }
        if (status != null && !PROJECT_STATUSES.contains(status)) {
            throw invalidInput();
        }
        return new ScheduleCriteria(startDate, endDate, "ALL".equals(status) ? null : status, professionalRole(role),
                mine(mineOnly), channel(channelId), search(keyword));
    }

    private static LocalDate date(String input) {
        if (input == null || !input.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
            throw invalidRange();
        }
        try {
            LocalDate date = LocalDate.parse(input);
            if (date.getYear() < 1) {
                throw invalidRange();
            }
            return date;
        } catch (DateTimeParseException exception) {
            throw invalidRange();
        }
    }

    private static UserRoleName professionalRole(String value) {
        if (value == null || "ALL".equals(value)) {
            return null;
        }
        try {
            return UserRoleName.valueOf(value);
        } catch (IllegalArgumentException exception) {
            throw invalidInput();
        }
    }

    private static boolean mine(String value) {
        if (value == null || "false".equalsIgnoreCase(value)) {
            return false;
        }
        if ("true".equalsIgnoreCase(value)) {
            return true;
        }
        throw invalidInput();
    }

    private static Long channel(String value) {
        if (value == null) {
            return null;
        }
        if (!value.matches("[0-9]+")) {
            throw invalidInput();
        }
        try {
            long channelId = Long.parseLong(value);
            if (channelId > 0) {
                return channelId;
            }
        } catch (NumberFormatException exception) {
            throw invalidInput();
        }
        throw invalidInput();
    }

    private static String search(String value) {
        if (value == null) {
            return null;
        }
        String keyword = value.strip();
        if (keyword.codePointCount(0, keyword.length()) > 50) {
            throw invalidInput();
        }
        return keyword.isEmpty() ? null : keyword.toLowerCase(Locale.ROOT);
    }

    private static ApiException invalidRange() {
        return new ApiException(ApiErrorCode.INVALID_DATE_RANGE);
    }

    private static ApiException invalidInput() {
        return new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
    }
}
