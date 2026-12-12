package com.yms.settlement.controller;

import com.yms._core.response.ApiResponse;
import com.yms._core.security.YmsPrincipal;
import com.yms.settlement.dto.SettlementDtos.MyDetail;
import com.yms.settlement.dto.SettlementDtos.MySummary;
import com.yms.settlement.dto.SettlementDtos.Page;
import com.yms.settlement.dto.SettlementFilter;
import com.yms.settlement.service.SettlementReadService;
import jakarta.validation.constraints.Positive;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 제작팀 작업자가 자신의 정산을 조회하는 API다. */
@RestController
@RequestMapping("/api/users/me/settlements")
public class MySettlementApiController {
    private final SettlementReadService reads;

    /** 본인 정산 조회 트랜잭션을 연결한다. */
    public MySettlementApiController(SettlementReadService reads) {
        this.reads = reads;
    }

    /** 지정한 제작팀에서 현재 사용자의 정산 목록을 반환한다. */
    @GetMapping
    public ApiResponse<Page<MySummary>> list(@AuthenticationPrincipal YmsPrincipal principal,
            @Positive @RequestParam long workspaceId, @RequestParam(required = false) String periodStart,
            @RequestParam(required = false) String periodEnd, @RequestParam(required = false) String status,
            @RequestParam(required = false) String page, @RequestParam(required = false) String size) {
        SettlementFilter filter = SettlementFilter.parse(periodStart, periodEnd, null, status, page, size);
        return ApiResponse.success(reads.myList(workspaceId, principal.userId(), filter));
    }

    /** 본인에게 귀속된 정산의 작업별 지급 금액과 원본 정보를 반환한다. */
    @GetMapping("/{settlementId}")
    public ApiResponse<MyDetail> detail(@AuthenticationPrincipal YmsPrincipal principal,
            @Positive @PathVariable long settlementId, @Positive @RequestParam long workspaceId) {
        return ApiResponse.success(reads.myDetail(workspaceId, principal.userId(), settlementId));
    }
}
