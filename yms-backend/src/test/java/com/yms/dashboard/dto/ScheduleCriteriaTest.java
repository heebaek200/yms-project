package com.yms.dashboard.dto;

import java.time.LocalDate;
import java.util.stream.Stream;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.user.entity.UserRoleName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

class ScheduleCriteriaTest {
    @Test
    void retainsIndependentScheduleFiltersAndAcceptsALeapDay() {
        ScheduleCriteria criteria = ScheduleCriteria.parse("2028-02-29", "2028-02-29", "CANCELLED", "EDITOR",
                "true", Long.toString(Long.MAX_VALUE), "  Final 50% 컷  ");

        assertThat(criteria.startDate()).isEqualTo(LocalDate.of(2028, 2, 29));
        assertThat(criteria.endDate()).isEqualTo(criteria.startDate());
        assertThat(criteria.status()).isEqualTo("CANCELLED");
        assertThat(criteria.role()).isEqualTo(UserRoleName.EDITOR);
        assertThat(criteria.mineOnly()).isTrue();
        assertThat(criteria.channelId()).isEqualTo(Long.MAX_VALUE);
        assertThat(criteria.keyword()).isEqualTo("final 50% 컷");
    }

    @Test
    void appliesDefaultsAndCountsSearchCharactersAsCodePoints() {
        String search = "\uD83D\uDE00".repeat(50);
        ScheduleCriteria defaults = ScheduleCriteria.parse("2028-02-28", "2028-03-01", "ALL", "ALL",
                null, null, "   ");

        assertThat(defaults.status()).isNull();
        assertThat(defaults.role()).isNull();
        assertThat(defaults.channelId()).isNull();
        assertThat(defaults.keyword()).isNull();
        assertThat(defaults.mineOnly()).isFalse();
        assertThat(ScheduleCriteria.parse("2028-02-28", "2028-03-01", null, null, null, null, search).keyword())
                .isEqualTo(search);
    }

    @ParameterizedTest(name = "{0} ... {1}")
    @MethodSource("invalidDates")
    void rejectsMissingInvalidAndReversedDates(String start, String end) {
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> ScheduleCriteria.parse(start, end, null, null, null, null, null))
                .satisfies(error -> assertThat(error.code()).isEqualTo(ApiErrorCode.INVALID_DATE_RANGE));
    }

    static Stream<Arguments> invalidDates() {
        return Stream.of(Arguments.of(null, "2026-02-28"),
                Arguments.of("2026-02-01", null),
                Arguments.of("2026-02-29", "2026-03-01"),
                Arguments.of("2026-2-1", "2026-03-01"),
                Arguments.of("0000-01-01", "2026-03-01"),
                Arguments.of("2026-03-01", "2026-02-28"));
    }

    @ParameterizedTest
    @MethodSource("invalidFilters")
    void rejectsUnknownCodesNonBooleanFlagsAndOutOfRangeSearchInputs(String status, String role,
            String mineOnly, String channelId, String keyword) {
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> ScheduleCriteria.parse("2026-01-01", "2026-01-01",
                        status, role, mineOnly, channelId, keyword))
                .satisfies(error -> assertThat(error.code()).isEqualTo(ApiErrorCode.INVALID_INPUT_VALUE));
    }

    static Stream<Arguments> invalidFilters() {
        return Stream.of(Arguments.of("COMPLETED", null, null, null, null),
                Arguments.of(null, "OWNER", null, null, null),
                Arguments.of(null, null, "1", null, null),
                Arguments.of(null, null, null, "0", null),
                Arguments.of(null, null, null, "9223372036854775808", null),
                Arguments.of(null, null, null, null, "\uD83D\uDE00".repeat(51)));
    }
}
