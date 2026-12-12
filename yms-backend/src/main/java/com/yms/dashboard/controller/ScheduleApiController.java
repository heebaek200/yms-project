package com.yms.dashboard.controller;

import com.yms._core.response.ApiResponse;
import com.yms._core.security.YmsPrincipal;
import com.yms.dashboard.dto.ScheduleCriteria;
import com.yms.dashboard.dto.ScheduleResponse;
import com.yms.dashboard.service.ScheduleReadService;
import jakarta.validation.constraints.Positive;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 제작팀에서 접근할 수 있는 작업 일정과 오늘 마감 작업을 반환한다. */
@RestController
@RequestMapping("/api/workspaces/{workspaceId}/dashboard/schedule")
public class ScheduleApiController {
    private final ScheduleReadService schedules;

    /** 일정 API의 조회 트랜잭션을 연결한다. */
    public ScheduleApiController(ScheduleReadService schedules) {
        this.schedules = schedules;
    }

    /** 제작팀 일정, 역할 및 검색 조건을 검증해 현재 사용자의 달력을 조회한다. */
    @GetMapping
    public ApiResponse<ScheduleResponse> read(@AuthenticationPrincipal YmsPrincipal principal,
            @Positive @PathVariable long workspaceId, @RequestParam(required = false) String startDate,
            @RequestParam(required = false) String endDate, @RequestParam(required = false) String status,
            @RequestParam(required = false) String role, @RequestParam(required = false) String mineOnly,
            @RequestParam(required = false) String channelId, @RequestParam(required = false) String keyword) {
        ScheduleCriteria criteria = ScheduleCriteria.parse(startDate, endDate, status, role, mineOnly, channelId,
                keyword);
        return ApiResponse.success(schedules.read(workspaceId, principal.userId(), criteria));
    }
}
