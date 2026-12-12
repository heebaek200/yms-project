package com.yms.settlement.dto;

import java.time.Instant;
import java.util.List;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.settlement.dto.SettlementFilter.DateRange;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

class SettlementFilterTest {
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void acceptsLeapDayAsAWholeSeoulDayAndRejectsImpossibleOrReversedDates() {
        DateRange leapDay = DateRange.parse("2024-02-29", "2024-02-29", true);
        assertThat(leapDay.startsAt()).isEqualTo(Instant.parse("2024-02-28T15:00:00Z"));
        assertThat(leapDay.endsBefore()).isEqualTo(Instant.parse("2024-02-29T15:00:00Z"));

        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> DateRange.parse("2026-02-29", "2026-03-01", true))
                .satisfies(error -> assertThat(error.code()).isEqualTo(ApiErrorCode.INVALID_SETTLEMENT_PERIOD));
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> DateRange.parse("2026-03-02", "2026-03-01", true))
                .satisfies(error -> assertThat(error.code()).isEqualTo(ApiErrorCode.INVALID_SETTLEMENT_PERIOD));
    }

    @Test
    void rejectsVersionValuesThatAreNotPositiveJsonIntegers() {
        List<String> invalid = List.of("0", "-1", "1.0", "\"1\"", "9223372036854775808", "null");
        for (String version : invalid) {
            assertThatExceptionOfType(ApiException.class)
                    .isThrownBy(() -> SettlementFilter.positive(json.readTree(version)))
                    .satisfies(error -> assertThat(error.code()).isEqualTo(ApiErrorCode.INVALID_INPUT_VALUE));
        }
        assertThat(SettlementFilter.positive(json.readTree("1"))).isOne();
    }
}
