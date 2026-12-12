package com.yms.task.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Set;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.validation.ApiInput;
import com.yms.task.dto.TaskDetailsRequest;
import com.yms.task.entity.ProjectTask;
import tools.jackson.databind.JsonNode;

/** 작업의 생성과 부분 수정에 동일한 정규화와 값 검증을 적용한다. */
record TaskValues(long taskTypeId, long assigneeId, String content,
                  LocalDate startDate, LocalDate endDate, BigDecimal workerAmount) {
    private static final BigDecimal MAXIMUM_AMOUNT = new BigDecimal("9999999999999.99");
    private static final Set<String> STATUSES = Set.of("WAITING", "PROGRESS", "REVIEW", "COMPLETED");

    static TaskValues from(TaskDetailsRequest input, ProjectTask previous) {
        long taskType = input.taskTypeId() == null && previous != null ? previous.getTaskTypeId()
                : identifier(input.taskTypeId());
        long assignee = input.assigneeProjectMemberId() == null && previous != null
                ? previous.getAssigneeProjectMemberId() : identifier(input.assigneeProjectMemberId());
        String content = input.content() == null && previous != null ? previous.getContent()
                : ApiInput.optionalText(input.content(), 150);
        LocalDate start = input.startDate() == null && previous != null ? previous.getStartDate()
                : date(input.startDate());
        LocalDate end = input.endDate() == null && previous != null ? previous.getEndDate() : date(input.endDate());
        BigDecimal amount = input.workerAmount() == null && previous != null ? previous.getWorkerAmount()
                : amount(input.workerAmount());
        if (start != null && end != null && end.isBefore(start)) {
            throw invalid();
        }
        return new TaskValues(taskType, assignee, content, start, end, amount);
    }

    static long identifier(JsonNode value) {
        return integer(value, 1L);
    }

    static long version(JsonNode value) {
        return integer(value, 0L);
    }

    static String status(JsonNode value) {
        if (value == null || !value.isString() || !STATUSES.contains(value.stringValue())) {
            throw invalid();
        }
        return value.stringValue();
    }

    private static long integer(JsonNode value, long minimum) {
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < minimum) {
            throw invalid();
        }
        return value.longValue();
    }

    private static LocalDate date(JsonNode value) {
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isString() || !value.stringValue().matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
            throw invalid();
        }
        try {
            LocalDate parsed = LocalDate.parse(value.stringValue());
            if (parsed.getYear() > 0) {
                return parsed;
            }
        } catch (DateTimeParseException exception) {
            throw invalid();
        }
        throw invalid();
    }

    private static BigDecimal amount(JsonNode value) {
        if (value == null || !value.isString() || !value.stringValue().matches("[0-9]+(\\.[0-9]{1,2})?")) {
            throw invalid();
        }
        BigDecimal parsed = new BigDecimal(value.stringValue());
        if (parsed.compareTo(MAXIMUM_AMOUNT) > 0) {
            throw invalid();
        }
        return parsed.setScale(2);
    }

    private static ApiException invalid() {
        return new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
    }
}
