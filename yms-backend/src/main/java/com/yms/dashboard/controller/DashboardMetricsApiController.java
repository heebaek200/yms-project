package com.yms.dashboard.controller;

import com.yms._core.response.ApiResponse;
import com.yms._core.security.YmsPrincipal;
import com.yms.dashboard.dto.DashboardMetricsOperations;
import com.yms.dashboard.dto.DashboardMetricsSummary;
import com.yms.dashboard.service.DashboardMetricsService;
import jakarta.validation.constraints.Positive;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 현재 제작팀의 Dashboard 요약과 관리용 운영 현황 API입니다. */
@RestController
@RequestMapping("/api/workspaces/{workspaceId}/dashboard")
public class DashboardMetricsApiController {
    private final DashboardMetricsService metrics;

    /** 각 대시보드 조회를 권한과 집계를 처리하는 서비스에 연결합니다. */
    public DashboardMetricsApiController(DashboardMetricsService metrics) {
        this.metrics = metrics;
    }

    /** 현재 멤버가 열 수 있는 작업과 프로젝트의 요약 카드 값을 반환합니다. */
    @GetMapping("/summary")
    public ApiResponse<DashboardMetricsSummary> summary(@AuthenticationPrincipal YmsPrincipal principal,
            @Positive @PathVariable long workspaceId) {
        return ApiResponse.success(metrics.summary(principal.userId(), workspaceId));
    }

    /** 활성 관리자가 속한 제작팀의 프로젝트와 업무량 지표를 반환합니다. */
    @GetMapping("/operations")
    public ApiResponse<DashboardMetricsOperations> operations(@AuthenticationPrincipal YmsPrincipal principal,
            @Positive @PathVariable long workspaceId) {
        return ApiResponse.success(metrics.operations(principal.userId(), workspaceId));
    }
}
