package com.yms.finance.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.function.Function;

import com.yms.finance.entity.FinancialEntryValues;

/** 비용·수익의 서로 다른 식별자와 유형 필드명을 보존한다. */
public final class FinancialEntryResponse {
    private FinancialEntryResponse() {
    }

    /** 비용 항목의 발생 정보와 화면 표시용 귀속 정보를 반환한다. */
    public record Expense(long expenseId, String scopeType, Long channelId, Long projectGroupId, Long projectId,
            String expenseType, String amount, LocalDate occurredOn, String memo, String targetName,
            boolean targetDeleted, String status, long version) {
    }

    /** 수익 항목의 발생 정보와 화면 표시용 귀속 정보를 반환한다. */
    public record Revenue(long revenueId, String scopeType, Long channelId, Long projectGroupId, Long projectId,
            String revenueType, String amount, LocalDate occurredOn, String memo, String targetName,
            boolean targetDeleted, String status, long version) {
    }

    /** 두 응답에서 공통으로 사용하는 조회 결과다. */
    public record Entry(long id, FinancialEntryValues values, String targetName, boolean targetDeleted, String status,
            long version) {
        /** 비용의 이름으로 동일 원장을 표현한다. */
        public Expense expense() {
            return new Expense(id, values.scopeType(), values.channelId(), values.projectGroupId(), values.projectId(),
                    values.entryType(), values.amount().setScale(2).toPlainString(), values.occurredOn(), values.memo(),
                    targetName, targetDeleted, status, version);
        }

        /** 수익의 이름으로 동일 원장을 표현한다. */
        public Revenue revenue() {
            return new Revenue(id, values.scopeType(), values.channelId(), values.projectGroupId(), values.projectId(),
                    values.entryType(), values.amount().setScale(2).toPlainString(), values.occurredOn(), values.memo(),
                    targetName, targetDeleted, status, version);
        }
    }

    /** 필터를 통과한 전체 건수와 마지막 페이지로 보정한 페이지 번호를 반환한다. */
    public record Page<T>(List<T> items, long totalCount, long page, int size) {
        /** 페이지 범위를 유지하면서 비용 또는 수익 응답으로 행을 변환한다. */
        public <R> Page<R> map(Function<T, R> mapper) {
            return new Page<>(items.stream().map(mapper).toList(), totalCount, page, size);
        }
    }
}
