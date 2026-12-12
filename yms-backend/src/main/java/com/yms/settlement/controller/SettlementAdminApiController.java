package com.yms.settlement.controller;

import java.util.List;

import com.yms._core.response.ApiResponse;
import com.yms._core.security.YmsPrincipal;
import com.yms.settlement.dto.SettlementDtos.AdminDetail;
import com.yms.settlement.dto.SettlementDtos.AdminSummary;
import com.yms.settlement.dto.SettlementDtos.Candidate;
import com.yms.settlement.dto.SettlementDtos.CreateRequest;
import com.yms.settlement.dto.SettlementDtos.Deletion;
import com.yms.settlement.dto.SettlementDtos.Page;
import com.yms.settlement.dto.SettlementDtos.Recalculation;
import com.yms.settlement.dto.SettlementDtos.VersionRequest;
import com.yms.settlement.dto.SettlementFilter;
import com.yms.settlement.dto.SettlementFilter.DateRange;
import com.yms.settlement.service.SettlementReadService;
import com.yms.settlement.service.SettlementWriteService;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 제작팀 관리자가 지급 대상과 정산 진행 상태를 관리하는 API다. */
@RestController
@RequestMapping("/api/workspaces/{workspaceId}")
public class SettlementAdminApiController {
    private final SettlementReadService reads;
    private final SettlementWriteService writes;

    /** 관리자 정산의 조회·변경 트랜잭션을 연결한다. */
    public SettlementAdminApiController(SettlementReadService reads, SettlementWriteService writes) {
        this.reads = reads;
        this.writes = writes;
    }

    /** 제작팀 정산을 날짜·작업자·상태 조건으로 조회한다. */
    @GetMapping("/settlements")
    public ApiResponse<Page<AdminSummary>> list(@AuthenticationPrincipal YmsPrincipal principal,
            @Positive @PathVariable long workspaceId, @RequestParam(required = false) String periodStart,
            @RequestParam(required = false) String periodEnd, @RequestParam(required = false) String workerMemberId,
            @RequestParam(required = false) String status, @RequestParam(required = false) String page,
            @RequestParam(required = false) String size) {
        SettlementFilter filter = SettlementFilter.parse(periodStart, periodEnd, workerMemberId, status, page, size);
        return ApiResponse.success(reads.adminList(workspaceId, principal.userId(), filter));
    }

    /** 지정한 기간에 미정산 작업이 있는 작업자와 지급 후보 합계를 조회한다. */
    @GetMapping("/settlement-candidates")
    public ApiResponse<List<Candidate>> candidates(@AuthenticationPrincipal YmsPrincipal principal,
            @Positive @PathVariable long workspaceId, @RequestParam(required = false) String periodStart,
            @RequestParam(required = false) String periodEnd) {
        return ApiResponse.success(reads.candidates(workspaceId, principal.userId(),
                DateRange.parse(periodStart, periodEnd, true)));
    }

    /** 작업자의 지급 후보를 점유하고 검토할 정산 초안을 생성한다. */
    @PostMapping("/settlements")
    public ResponseEntity<ApiResponse<AdminDetail>> create(@AuthenticationPrincipal YmsPrincipal principal,
            @Positive @PathVariable long workspaceId, @RequestBody CreateRequest input) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(writes.create(workspaceId,
                principal.userId(), SettlementFilter.positive(input.workerMemberId()),
                DateRange.required(input.periodStart(), input.periodEnd()))));
    }

    /** 지급 항목과 진행 이력을 포함한 정산 상세를 반환한다. */
    @GetMapping("/settlements/{settlementId}")
    public ApiResponse<AdminDetail> detail(@AuthenticationPrincipal YmsPrincipal principal,
            @Positive @PathVariable long workspaceId, @Positive @PathVariable long settlementId) {
        return ApiResponse.success(reads.adminDetail(workspaceId, principal.userId(), settlementId));
    }

    /** 지급 후보를 다시 계산하고 이전 초안과 비교한 차이를 반환한다. */
    @PostMapping("/settlements/{settlementId}/recalculate")
    public ApiResponse<Recalculation> recalculate(@AuthenticationPrincipal YmsPrincipal principal,
            @Positive @PathVariable long workspaceId, @Positive @PathVariable long settlementId,
            @RequestBody VersionRequest input) {
        return ApiResponse.success(writes.recalculate(workspaceId, principal.userId(), settlementId,
                SettlementFilter.positive(input.expectedVersion())));
    }

    /** 초안과 지급 작업 점유를 함께 삭제한다. */
    @DeleteMapping("/settlements/{settlementId}")
    public ApiResponse<Deletion> delete(@AuthenticationPrincipal YmsPrincipal principal,
            @Positive @PathVariable long workspaceId, @Positive @PathVariable long settlementId,
            @RequestBody VersionRequest input) {
        return ApiResponse.success(writes.delete(workspaceId, principal.userId(), settlementId,
                SettlementFilter.positive(input.expectedVersion())));
    }

    /** 검토한 후보를 확인하고 정산 금액과 이름 스냅샷을 확정한다. */
    @PostMapping("/settlements/{settlementId}/confirm")
    public ApiResponse<AdminDetail> confirm(@AuthenticationPrincipal YmsPrincipal principal,
            @Positive @PathVariable long workspaceId, @Positive @PathVariable long settlementId,
            @RequestBody VersionRequest input) {
        return ApiResponse.success(writes.confirm(workspaceId, principal.userId(), settlementId,
                SettlementFilter.positive(input.expectedVersion())));
    }

    /** 확정된 정산의 지급 완료 사실을 기록한다. */
    @PostMapping("/settlements/{settlementId}/mark-paid")
    public ApiResponse<AdminDetail> markPaid(@AuthenticationPrincipal YmsPrincipal principal,
            @Positive @PathVariable long workspaceId, @Positive @PathVariable long settlementId,
            @RequestBody VersionRequest input) {
        return ApiResponse.success(writes.markPaid(workspaceId, principal.userId(), settlementId,
                SettlementFilter.positive(input.expectedVersion())));
    }
}
