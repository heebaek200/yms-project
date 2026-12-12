package com.yms.analytics.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.security.ResourceAccessGuard;
import com.yms.analytics.dto.AnalyticsFilter;
import com.yms.analytics.dto.AnalyticsFilter.Input;
import com.yms.analytics.dto.AnalyticsResponse;
import com.yms.analytics.dto.AnalyticsResponse.Financial;
import com.yms.analytics.dto.AnalyticsResponse.GroupDirectFinancial;
import com.yms.analytics.dto.AnalyticsResponse.ProjectGroupRow;
import com.yms.analytics.dto.AnalyticsResponse.ProjectRow;
import com.yms.analytics.dto.AnalyticsResponse.RevenueTotal;
import com.yms.analytics.repository.AnalyticsQueries;
import com.yms.analytics.repository.AnalyticsQueries.Group;
import com.yms.analytics.repository.AnalyticsQueries.Project;
import com.yms.analytics.repository.AnalyticsQueries.Revenue;
import com.yms.analytics.repository.AnalyticsQueries.Scope;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 실제 장부와 완료 작업을 프로젝트·그룹 단위로 분석합니다. */
@Service
public class AnalyticsService {
    private static final List<String> REVENUE_ORDER = List.of("YOUTUBE_PLATFORM", "SPONSORSHIP", "AFFILIATE",
            "MERCHANDISE", "MEMBERSHIP", "OTHER");
    private static final Amounts ZERO = new Amounts(BigDecimal.ZERO, BigDecimal.ZERO);
    private final ResourceAccessGuard access;
    private final AnalyticsQueries queries;

    /** 제작팀 접근 검사와 재무 출처 조회에 사용할 의존성을 받습니다. */
    public AnalyticsService(ResourceAccessGuard access, AnalyticsQueries queries) {
        this.access = access;
        this.queries = queries;
    }

    /** 재무 금액과 분석 범위를 하나의 읽기 스냅샷에서 계산합니다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AnalyticsResponse analyze(long userId, long workspaceId, Input request) {
        String role = access.requireWorkspaceMembership(userId, workspaceId);
        if (!"OWNER".equals(role) && !"ADMIN".equals(role)) {
            throw new ApiException(ApiErrorCode.FORBIDDEN_FINANCE_ACCESS);
        }
        AnalyticsFilter filter = request.validated();
        queries.validateTargets(workspaceId, filter);
        List<Project> projects = queries.projects(workspaceId, filter);
        List<Long> projectIds = projects.stream().map(Project::id).toList();
        Map<Long, BigDecimal> workers = queries.workers(filter, projectIds);
        Map<Long, BigDecimal> projectCosts = queries.expenses(workspaceId, filter, Scope.PROJECT, projectIds);
        List<Revenue> projectRevenue = queries.revenues(workspaceId, filter, Scope.PROJECT, projectIds);
        Map<Long, BigDecimal> projectIncomes = revenueAmounts(projectRevenue);

        Amounts total = ZERO;
        Map<Long, Amounts> projectAmountsByGroup = new HashMap<>();
        List<ProjectRow> rows = new ArrayList<>();
        for (Project project : projects) {
            BigDecimal cost = amount(workers, project.id()).add(amount(projectCosts, project.id()));
            Amounts financial = new Amounts(cost, amount(projectIncomes, project.id()));
            total = total.add(financial);
            if (project.groupId() != null) {
                projectAmountsByGroup.merge(project.groupId(), financial, Amounts::add);
            }
            rows.add(new ProjectRow(project.id(), project.title(), project.channelId(), project.channelName(),
                    project.groupId(), project.status(), project.archived(), project.deleted(), financial.view()));
        }

        Map<String, BigDecimal> revenueByType = new HashMap<>();
        addRevenueTypes(revenueByType, projectRevenue);
        List<ProjectGroupRow> groupRows = List.of();
        if ("PROJECT_GROUP".equals(filter.scopeType())) {
            GroupTotals grouped = groupTotals(workspaceId, filter, projectAmountsByGroup, revenueByType);
            total = grouped.total();
            groupRows = grouped.rows();
        }
        List<RevenueTotal> revenueRows = REVENUE_ORDER.stream().filter(revenueByType::containsKey)
                .map(type -> new RevenueTotal(type, money(revenueByType.get(type)))).toList();
        return new AnalyticsResponse(filter.scopeType(), total.view(), revenueRows, rows, groupRows);
    }

    private GroupTotals groupTotals(long workspaceId, AnalyticsFilter filter, Map<Long, Amounts> projects,
            Map<String, BigDecimal> revenueByType) {
        List<Group> groups = queries.groups(workspaceId, filter, projects.keySet());
        List<Long> ids = groups.stream().map(Group::id).toList();
        Map<Long, BigDecimal> costs = queries.expenses(workspaceId, filter, Scope.PROJECT_GROUP, ids);
        List<Revenue> groupRevenue = queries.revenues(workspaceId, filter, Scope.PROJECT_GROUP, ids);
        Map<Long, BigDecimal> incomes = revenueAmounts(groupRevenue);
        boolean includesDirect = filter.channelId() == null;
        if (includesDirect) {
            addRevenueTypes(revenueByType, groupRevenue);
        }
        List<ProjectGroupRow> rows = new ArrayList<>();
        Amounts total = ZERO;
        for (Group group : groups) {
            Amounts direct = new Amounts(amount(costs, group.id()), amount(incomes, group.id()));
            Amounts groupTotal = projects.getOrDefault(group.id(), ZERO).add(includesDirect ? direct : ZERO);
            total = total.add(groupTotal);
            rows.add(new ProjectGroupRow(group.id(), group.name(), group.status(), groupTotal.view(),
                    new GroupDirectFinancial(money(direct.cost()), money(direct.income()), includesDirect)));
        }
        return new GroupTotals(total, rows);
    }

    private static BigDecimal amount(Map<Long, BigDecimal> amounts, long target) {
        return Objects.requireNonNullElse(amounts.get(target), BigDecimal.ZERO);
    }

    private static Map<Long, BigDecimal> revenueAmounts(List<Revenue> revenues) {
        Map<Long, BigDecimal> amounts = new HashMap<>();
        revenues.forEach(revenue -> amounts.merge(revenue.targetId(), revenue.amount(), BigDecimal::add));
        return amounts;
    }

    private static void addRevenueTypes(Map<String, BigDecimal> amounts, List<Revenue> revenues) {
        revenues.forEach(revenue -> amounts.merge(revenue.type(), revenue.amount(), BigDecimal::add));
    }

    private static String money(BigDecimal value) {
        return value.setScale(2).toPlainString();
    }

    private record GroupTotals(Amounts total, List<ProjectGroupRow> rows) {
    }

    private record Amounts(BigDecimal cost, BigDecimal income) {
        private Amounts add(Amounts other) {
            return new Amounts(cost.add(other.cost), income.add(other.income));
        }

        private Financial view() {
            BigDecimal profit = income.subtract(cost);
            String roi = null;
            String ratio = null;
            if (cost.signum() != 0) {
                roi = profit.movePointRight(2).divide(cost, 6, RoundingMode.HALF_UP).toPlainString();
                ratio = income.divide(cost, 6, RoundingMode.HALF_UP).toPlainString();
            }
            return new Financial(money(cost), money(income), money(profit), roi, ratio);
        }
    }
}
