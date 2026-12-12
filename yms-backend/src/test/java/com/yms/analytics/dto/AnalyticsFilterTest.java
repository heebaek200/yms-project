package com.yms.analytics.dto;

import java.time.Instant;
import java.util.List;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.analytics.dto.AnalyticsFilter.Input;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AnalyticsFilterTest {
    @Test
    void aSingleSeoulLeapDayIncludesItsStartAndExcludesTheFollowingMidnight() {
        AnalyticsFilter leapDay = new Input("PROJECT", "2024-02-29", "2024-02-29", null, null, null, null).validated();
        assertThat(leapDay.completedFrom()).isEqualTo(Instant.parse("2024-02-28T15:00:00Z"));
        assertThat(leapDay.completedBefore()).isEqualTo(Instant.parse("2024-02-29T15:00:00Z"));
    }

    @Test
    void eitherPeriodBoundaryCanBeOmittedWithoutMakingTheGroupAProjectSelector() {
        AnalyticsFilter lower = new Input("PROJECT_GROUP", "2026-01-01", null, null, "2", null, null).validated();
        assertThat(lower.completedFrom()).isEqualTo(Instant.parse("2025-12-31T15:00:00Z"));
        assertThat(lower.completedBefore()).isNull();
        assertThat(lower.hasProjectSelector()).isFalse();
        AnalyticsFilter upper = new Input("PROJECT_GROUP", null, "2026-12-31", "4", "2", null, null).validated();
        assertThat(upper.completedFrom()).isNull();
        assertThat(upper.completedBefore()).isEqualTo(Instant.parse("2026-12-31T15:00:00Z"));
        assertThat(upper.hasProjectSelector()).isTrue();
    }

    @Test
    void separatesDateErrorsFromInvalidSelectorSyntax() {
        for (Input invalidDate : List.of(
                new Input("PROJECT", "2023-02-29", null, null, null, null, null),
                new Input("PROJECT", "2026-11-02", "2026-10-31", null, null, null, null),
                new Input("PROJECT", null, "2026-12-31T00:00:00", null, null, null, null))) {
            assertThatThrownBy(invalidDate::validated).isInstanceOfSatisfying(ApiException.class,
                    failure -> assertThat(failure.code()).isEqualTo(ApiErrorCode.INVALID_DATE_RANGE));
        }
        for (Input invalidSelector : List.of(
                new Input(null, null, null, null, null, null, null),
                new Input("PROJECT_GROUP", null, null, null, "9223372036854775808", null, null),
                new Input("PROJECT", null, null, null, null, "0", null),
                new Input("PROJECT", null, null, "2.0", null, null, null),
                new Input("PROJECT", null, null, null, null, null, "ACTIVE"))) {
            assertThatThrownBy(invalidSelector::validated).isInstanceOfSatisfying(ApiException.class,
                    failure -> assertThat(failure.code()).isEqualTo(ApiErrorCode.INVALID_FILTER_OPTION));
        }
    }
}
