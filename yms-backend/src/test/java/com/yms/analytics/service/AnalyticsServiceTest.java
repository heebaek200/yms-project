package com.yms.analytics.service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import com.yms._core.security.ResourceAccessGuard;
import com.yms.analytics.dto.AnalyticsFilter.Input;
import com.yms.analytics.dto.AnalyticsResponse;
import com.yms.analytics.dto.AnalyticsResponse.Financial;
import com.yms.analytics.repository.AnalyticsQueries;
import com.yms.analytics.repository.AnalyticsQueries.Project;
import com.yms.analytics.repository.AnalyticsQueries.Revenue;
import com.yms.analytics.repository.AnalyticsQueries.Scope;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AnalyticsServiceTest {
    @Test
    void roundsNegativeAndPositiveTiesAndComputesSummaryFromMoneyTotals() {
        ResourceAccessGuard access = mock(ResourceAccessGuard.class);
        AnalyticsQueries queries = mock(AnalyticsQueries.class);
        List<Long> ids = List.of(49L, 50L, 51L);
        when(access.requireWorkspaceMembership(1, 3)).thenReturn("ADMIN");
        when(queries.projects(eq(3L), any())).thenReturn(List.of(
                new Project(49, "Negative ROI tie", 4, "Channel", null, "UPLOADED", false, false),
                new Project(50, "Positive ratio tie", 4, "Channel", null, "UPLOADED", false, false),
                new Project(51, "No costs", 4, "Channel", null, "UPLOADED", false, false)));
        when(queries.workers(any(), eq(ids))).thenReturn(Map.of(
                49L, new BigDecimal("2000000.00"), 50L, new BigDecimal("20000.00")));
        when(queries.expenses(eq(3L), any(), eq(Scope.PROJECT), eq(ids))).thenReturn(Map.of());
        when(queries.revenues(eq(3L), any(), eq(Scope.PROJECT), eq(ids))).thenReturn(List.of(
                new Revenue(49, "OTHER", new BigDecimal("1999999.99")),
                new Revenue(50, "OTHER", new BigDecimal("20000.01")),
                new Revenue(51, "OTHER", new BigDecimal("0.01"))));

        AnalyticsResponse result = new AnalyticsService(access, queries).analyze(1, 3,
                new Input("PROJECT", null, null, null, null, null, null));

        assertThat(result.projects().get(0).financial())
                .isEqualTo(new Financial("2000000.00", "1999999.99", "-0.01", "-0.000001", "1.000000"));
        assertThat(result.projects().get(1).financial())
                .isEqualTo(new Financial("20000.00", "20000.01", "0.01", "0.000050", "1.000001"));
        assertThat(result.projects().get(2).financial())
                .isEqualTo(new Financial("0.00", "0.01", "0.01", null, null));
        assertThat(result.financial())
                .isEqualTo(new Financial("2020000.00", "2020000.01", "0.01", "0.000000", "1.000000"));
        assertThat(result.revenueByType()).containsExactly(new AnalyticsResponse.RevenueTotal("OTHER", "2020000.01"));
    }
}
