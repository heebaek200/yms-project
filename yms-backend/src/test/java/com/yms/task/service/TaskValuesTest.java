package com.yms.task.service;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.task.dto.TaskDetailsRequest;
import com.yms.task.entity.ProjectTask;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TaskValuesTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final LocalDate FIRST_DAY = LocalDate.of(2026, 9, 2);
    private static final LocalDate SECOND_DAY = LocalDate.of(2026, 9, 3);

    @Test
    void acceptsMaximumPayableAmountAndSameDaySchedule() {
        TaskValues values = TaskValues.from(request("""
                {"taskTypeId":20,"assigneeProjectMemberId":30,"content":"  Review the cut  ",
                 "workerAmount":"9999999999999.99","startDate":"2026-09-02","endDate":"2026-09-02"}
                """), null);

        assertThat(values.content()).isEqualTo("Review the cut");
        assertThat(values.workerAmount()).isEqualTo(new BigDecimal("9999999999999.99"));
        assertThat(values.startDate()).isEqualTo(FIRST_DAY);
        assertThat(values.endDate()).isEqualTo(FIRST_DAY);
    }

    @ParameterizedTest
    @ValueSource(strings = {"-0.01", "0.001", "10000000000000.00", "1e1"})
    void rejectsNegativeFractionalOverflowAndScientificPayableAmounts(String amount) {
        TaskDetailsRequest input = request("""
                {"taskTypeId":20,"assigneeProjectMemberId":30,"workerAmount":"%s"}
                """.formatted(amount));
        assertInvalid(input, null);
    }

    @Test
    void rejectsJsonNumberWhereDecimalStringIsRequired() {
        assertInvalid(request("""
                {"taskTypeId":20,"assigneeProjectMemberId":30,"workerAmount":0}
                """), null);
    }

    @Test
    void clearsOnlyExplicitlyProvidedNullableFieldsDuringPartialEdit() {
        ProjectTask previous = existingTask();
        TaskValues changed = TaskValues.from(request("""
                {"expectedVersion":0,"content":null,"startDate":null}
                """), previous);

        assertThat(changed.content()).isNull();
        assertThat(changed.startDate()).isNull();
        assertThat(changed.endDate()).isEqualTo(SECOND_DAY);
        assertThat(changed.workerAmount()).isEqualTo(new BigDecimal("12.30"));
        assertThat(changed.taskTypeId()).isEqualTo(20);
        assertThat(changed.assigneeId()).isEqualTo(30);
        assertThat(previous.getContent()).isEqualTo("Original cut");
    }

    @Test
    void validatesUpdatedScheduleAgainstTheRetainedEndDate() {
        ProjectTask previous = existingTask();
        assertInvalid(request("""
                {"expectedVersion":0,"startDate":"2026-09-04"}
                """), previous);

        assertThat(previous.getStartDate()).isEqualTo(FIRST_DAY);
        assertThat(previous.getEndDate()).isEqualTo(SECOND_DAY);
    }

    private static ProjectTask existingTask() {
        return ProjectTask.create(10, 20, 30, "Original cut", FIRST_DAY, SECOND_DAY, new BigDecimal("12.30"), 40,
                Instant.parse("2026-09-01T00:00:00Z"));
    }

    private static TaskDetailsRequest request(String body) {
        return JSON.readValue(body, TaskDetailsRequest.class);
    }

    private static void assertInvalid(TaskDetailsRequest request, ProjectTask previous) {
        assertThatThrownBy(() -> TaskValues.from(request, previous)).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.code()).isEqualTo(ApiErrorCode.INVALID_INPUT_VALUE));
    }
}
