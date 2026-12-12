package com.yms.task.dto;

import java.time.Instant;
import java.util.List;

/** 작업의 상태·필드 변경과 처리자 정보를 반환한다. */
public record TaskHistoryResponse(long historyId, String eventType, String fromStatus, String toStatus,
                                  String rejectionReason, String processedByName, Instant processedAt,
                                  List<ChangedField> changedFields) {
    /** 비교 대상이 담당자나 작업 종류라면 조회 시점의 표시 이름을 제공한다. */
    public record ChangedField(String field, String label, String previousValue, String nextValue) {
    }
}
