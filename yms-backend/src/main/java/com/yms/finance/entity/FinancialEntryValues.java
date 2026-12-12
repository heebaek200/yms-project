package com.yms.finance.entity;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 비용과 수익의 귀속 단위, 발생 금액 및 메모를 담는다. */
public record FinancialEntryValues(String scopeType, Long channelId, Long projectGroupId, Long projectId,
        String entryType, BigDecimal amount, LocalDate occurredOn, String memo) {
}
