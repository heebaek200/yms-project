package com.yms.finance.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.finance.dto.FinancialEntryRequest.Filter;
import com.yms.finance.entity.FinancialEntryValues;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FinancialEntryRequestTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> TYPES = Set.of("STUDIO", "ADVERTISING");

    @Test
    void normalizesZeroAndAcceptsTheExactMaximumAmount() {
        assertThat(workspaceAmount("\"0\"").amount().toPlainString()).isEqualTo("0.00");
        assertThat(workspaceAmount("\"2.1\"").amount().toPlainString()).isEqualTo("2.10");
        FinancialEntryValues max = workspaceAmount("\"9999999999999.99\"");
        assertThat(max.amount().toPlainString()).isEqualTo("9999999999999.99");
        assertThat(max.channelId()).isNull();
        assertThat(max.projectId()).isNull();
        assertThat(max.memo()).isNull();
        assertThat(max.occurredOn()).isEqualTo(LocalDate.of(2024, 2, 29));
    }

    @Test
    void rejectsMoneyOutsideStorageRangeAndAmountsThatCouldLosePrecision() {
        for (String input : List.of("\"10000000000000.00\"", "\"0.001\"", "\"1e2\"", "\"-0.01\"", "10.01", "null")) {
            assertThatThrownBy(() -> workspaceAmount(input)).as(input).isInstanceOfSatisfying(ApiException.class,
                    failure -> assertThat(failure.code()).isEqualTo(ApiErrorCode.INVALID_INPUT_VALUE));
        }
    }

    @Test
    void enforcesSingleDirectAttributionAndValidatesInclusiveListDates() {
        FinancialEntryValues group = expense("""
                {"scopeType":"PROJECT_GROUP","projectGroupId":22,"amount":"10.00","expenseType":"ADVERTISING",
                 "occurredOn":"2026-01-01","memo":"  홍보비  "}
                """);
        assertThat(group.projectGroupId()).isEqualTo(22L);
        assertThat(group.projectId()).isNull();
        assertThat(group.memo()).isEqualTo("홍보비");
        assertThatThrownBy(() -> expense("""
                {"scopeType":"PROJECT_GROUP","projectGroupId":22,"projectId":91,"amount":"10.00",
                 "expenseType":"ADVERTISING","occurredOn":"2026-01-01"}
                """)).isInstanceOfSatisfying(ApiException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ApiErrorCode.INVALID_INPUT_VALUE));

        Filter inclusive = filter("2024-02-29", "2024-02-29", "ALL");
        assertThat(inclusive.startDate()).isEqualTo(inclusive.endDate());
        assertThat(inclusive.status()).isNull();
        assertThat(filter(null, null, null).status()).isEqualTo("ACTIVE");
        assertThatThrownBy(() -> filter("2026-01-02", "2026-01-01", "ACTIVE"))
                .isInstanceOfSatisfying(ApiException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ApiErrorCode.INVALID_INPUT_VALUE));
    }

    private static FinancialEntryValues workspaceAmount(String amount) {
        return expense("""
                {"scopeType":"WORKSPACE","amount":%s,"expenseType":"STUDIO","occurredOn":"2024-02-29","memo":" "}
                """.formatted(amount));
    }

    private static FinancialEntryValues expense(String body) {
        return FinancialEntryRequest.values(JSON.readTree(body), "expenseType", TYPES);
    }

    private static Filter filter(String start, String end, String status) {
        return Filter.of(start, end, null, TYPES, null, null, null, null, status, null, null);
    }
}
