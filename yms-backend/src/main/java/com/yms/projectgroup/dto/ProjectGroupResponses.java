package com.yms.projectgroup.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** 그룹과 소속 프로젝트, 직접 귀속 재무 항목의 응답 형식을 정의합니다. */
public final class ProjectGroupResponses {
    private ProjectGroupResponses() {
    }

    /** 필터 범위에서 실제 선택된 그룹 페이지입니다. */
    public record Page(List<Summary> items, long totalCount, long page, int size) {
    }

    /** 목록에 표시하는 그룹 상태와 지급 예정액을 포함한 재무 합계입니다. */
    public record Summary(long projectGroupId, String name, String description, LocalDate startDate, LocalDate endDate,
            String status, Instant createdAt, long projectCount, String actualCost, String actualRevenue, String profit) {
    }

    /** 그룹이 보유한 프로젝트와 직접 재무 기록을 포함한 상세입니다. */
    public record Detail(long projectGroupId, String name, String description, LocalDate startDate, LocalDate endDate,
            String status, Instant createdAt, long projectCount, String actualCost, String actualRevenue, String profit,
            List<Project> projects, List<Entry> directExpenses, List<Entry> directRevenues, String roi) {
    }

    /** 논리 삭제되지 않은 소속 프로젝트와 해당 프로젝트의 직접 합계입니다. */
    public record Project(long projectId, long projectGroupId, String title, String channelName, String status,
                          long version, String workerAmount, String directExpenseAmount, String directRevenueAmount) {
    }

    /** 이 그룹에 직접 연결된 Expense 또는 Revenue 내역입니다. */
    public record Entry(long entryId, String entryType, String amount, LocalDate occurredOn, String memo, String status,
                        long version) {
    }

    /** 삭제한 그룹의 ID입니다. */
    public record Deleted(long projectGroupId) {
    }
}
