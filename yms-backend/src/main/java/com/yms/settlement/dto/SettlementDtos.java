package com.yms.settlement.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import tools.jackson.databind.JsonNode;

/** 관리자 정산과 개인 정산의 요청·응답 계약을 정의한다. */
public final class SettlementDtos {
    private SettlementDtos() {
    }

    /** 작업자와 지급 기간을 새 초안의 조건으로 전달한다. */
    public record CreateRequest(JsonNode workerMemberId, JsonNode periodStart, JsonNode periodEnd) {
    }

    /** 검토한 초안 또는 확정 상태의 정확한 버전을 제출한다. */
    public record VersionRequest(JsonNode expectedVersion) {
    }

    /** 기간에서 지급 대상 작업이 있는 작업자와 전체 지급 예정액을 나타낸다. */
    public record Candidate(long workerMemberId, String workerName, String memberStatus, long taskCount,
                            String totalAmount) {
    }

    /** 원본 프로젝트와 정산에 사용된 작업별 금액을 나타낸다. */
    public record Item(long settlementItemId, long taskId, long projectId, String projectTitle, boolean projectDeleted,
                       String taskTypeName, Instant completedAt, String amountSnapshot) {
    }

    /** 제작팀 관리자에게 표시할 정산 목록 행이다. */
    public record AdminSummary(long settlementId, long workerMemberId, String workerName, String memberStatus,
                               LocalDate periodStart, LocalDate periodEnd, String status, String totalAmount,
                               int version, String createdByName, Instant createdAt, String confirmedByName,
                               Instant confirmedAt, String paidByName, Instant paidAt, long taskCount) {
    }

    /** 제작팀 관리자에게 표시할 정산 상세와 작업별 지급 항목이다. */
    public record AdminDetail(long settlementId, long workerMemberId, String workerName, String memberStatus,
                              LocalDate periodStart, LocalDate periodEnd, String status, String totalAmount,
                              int version, String createdByName, Instant createdAt, String confirmedByName,
                              Instant confirmedAt, String paidByName, Instant paidAt, List<Item> settlementItems) {
    }

    /** 현재 작업자에게 귀속된 지급 내역의 목록 행이다. */
    public record MySummary(long settlementId, LocalDate periodStart, LocalDate periodEnd, String status,
                            long taskCount, String totalAmount) {
    }

    /** 현재 작업자에게 귀속된 지급 내역과 작업별 항목이다. */
    public record MyDetail(long settlementId, LocalDate periodStart, LocalDate periodEnd, String status,
                           long taskCount, String totalAmount, List<Item> settlementItems) {
    }

    /** 기간과 상태 필터를 적용한 1부터 시작하는 페이지다. */
    public record Page<T>(List<T> items, long totalCount, long page, int size) {
    }

    /** 재계산으로 지급액이 달라진 작업을 나타낸다. */
    public record AmountChange(long taskId, String previousAmount, String currentAmount) {
    }

    /** 재계산 전후의 추가·제거·금액 차이와 현재 상세를 반환한다. */
    public record Recalculation(AdminDetail settlement, List<Item> addedItems, List<Item> removedItems,
                                List<AmountChange> amountChanges, String previousTotalAmount) {
    }

    /** 삭제한 초안의 식별자를 반환한다. */
    public record Deletion(long settlementId) {
    }
}
