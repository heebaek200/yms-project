package com.yms.analytics.dto;

import java.util.List;

/** 프로젝트 또는 그룹 단위의 재무 집계와 실제 수익 출처입니다. */
public record AnalyticsResponse(String scopeType, Financial financial, List<RevenueTotal> revenueByType,
        List<ProjectRow> projects, List<ProjectGroupRow> projectGroups) {

    /** 비용·수익·손익은 소수 2자리, 계산 가능한 비율은 소수 6자리로 반환합니다. */
    public record Financial(String actualCost, String actualRevenue, String profit, String roi, String revenueCostRatio) {
    }

    /** 상단 수익에 실제 포함된 한 종류의 수익 합계입니다. */
    public record RevenueTotal(String revenueType, String amount) {
    }

    /** 집계된 재무 출처이며 보관 여부와 삭제 여부를 함께 표시합니다. */
    public record ProjectRow(long projectId, String title, long channelId, String channelName, Long projectGroupId,
            String status, boolean archived, boolean deleted, Financial financial) {
    }

    /** 선택한 소속 프로젝트의 합계와 직접 금액을 표시하는 그룹 행입니다. */
    public record ProjectGroupRow(long projectGroupId, String name, String status, Financial financial,
            GroupDirectFinancial directFinancial) {
    }

    /** 기간 안의 그룹 직접 금액과 상단 집계에 포함되는지 여부입니다. */
    public record GroupDirectFinancial(String actualCost, String actualRevenue, boolean includedInTotals) {
    }
}
