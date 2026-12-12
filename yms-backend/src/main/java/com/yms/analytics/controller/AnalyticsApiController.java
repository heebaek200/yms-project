package com.yms.analytics.controller;

import com.yms._core.response.ApiResponse;
import com.yms._core.security.YmsPrincipal;
import com.yms.analytics.dto.AnalyticsFilter.Input;
import com.yms.analytics.dto.AnalyticsResponse;
import com.yms.analytics.service.AnalyticsService;
import jakarta.validation.constraints.Positive;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 제작팀 관리자에게 기간과 속성으로 필터링할 수 있는 재무 분석을 제공합니다. */
@RestController
public class AnalyticsApiController {
    private final AnalyticsService analytics;

    /** 재무 분석 요청을 동일한 조회 서비스에 연결합니다. */
    public AnalyticsApiController(AnalyticsService analytics) {
        this.analytics = analytics;
    }

    /** 선택된 프로젝트 또는 그룹 범위의 분석 결과를 가져옵니다. */
    @GetMapping("/api/workspaces/{workspaceId}/analytics")
    public ApiResponse<AnalyticsResponse> analyze(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable @Positive long workspaceId, @RequestParam(required = false) String scopeType,
            @RequestParam(required = false) String startDate, @RequestParam(required = false) String endDate,
            @RequestParam(required = false) String channelId, @RequestParam(required = false) String projectGroupId,
            @RequestParam(required = false) String projectId, @RequestParam(required = false) String projectStatus) {
        return ApiResponse.success(analytics.analyze(principal.userId(), workspaceId, new Input(scopeType, startDate,
                endDate, channelId, projectGroupId, projectId, projectStatus)));
    }
}
