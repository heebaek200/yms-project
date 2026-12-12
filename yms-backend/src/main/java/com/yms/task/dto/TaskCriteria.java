package com.yms.task.dto;

import java.util.Set;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;

/** 작업의 조건, 삭제 범위, 직접 이동 대상과 페이지를 정의한다. */
public record TaskCriteria(String keyword, Long taskTypeId, Long assigneeProjectMemberId, String status,
                           boolean mineOnly, boolean deleted, Long anchorTaskId, int page, int size) {
    private static final Set<String> STATUSES = Set.of("ALL", "WAITING", "PROGRESS", "REVIEW", "COMPLETED");

    /** API가 지원하는 필터 값과 정수 범위를 적용한다. */
    public static TaskCriteria parse(String keyword, String taskType, String assignee, String status, String mineOnly,
            String deletedState, String anchor, String page, String size) {
        String selectedStatus = status == null ? "ALL" : status;
        String selectedDeletion = deletedState == null ? "ACTIVE" : deletedState;
        if (!STATUSES.contains(selectedStatus) || !Set.of("ACTIVE", "DELETED").contains(selectedDeletion)) {
            throw invalid();
        }
        String search = keyword == null ? "" : keyword.trim();
        return new TaskCriteria(search.isEmpty() ? null : search, number(taskType, 1, Long.MAX_VALUE),
                number(assignee, 1, Long.MAX_VALUE), selectedStatus, booleanValue(mineOnly),
                "DELETED".equals(selectedDeletion), number(anchor, 1, Long.MAX_VALUE),
                integer(page, 0, Integer.MAX_VALUE, 0), integer(size, 1, 100, 20));
    }

    /** 권한과 삭제 범위는 유지하고 화면 검색 조건만 제거한다. */
    public TaskCriteria withoutFilters() {
        return new TaskCriteria(null, null, null, "ALL", false, deleted, anchorTaskId, page, size);
    }

    private static int integer(String text, int minimum, int maximum, int defaultValue) {
        Long parsed = number(text, minimum, maximum);
        return parsed == null ? defaultValue : parsed.intValue();
    }

    private static Long number(String text, long minimum, long maximum) {
        if (text == null) {
            return null;
        }
        if (!text.matches("[0-9]+")) {
            throw invalid();
        }
        try {
            long value = Long.parseLong(text);
            if (value >= minimum && value <= maximum) {
                return value;
            }
        } catch (NumberFormatException exception) {
            throw invalid();
        }
        throw invalid();
    }

    private static boolean booleanValue(String text) {
        if (text == null || "false".equalsIgnoreCase(text)) {
            return false;
        }
        if ("true".equalsIgnoreCase(text)) {
            return true;
        }
        throw invalid();
    }

    private static ApiException invalid() {
        return new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
    }
}
