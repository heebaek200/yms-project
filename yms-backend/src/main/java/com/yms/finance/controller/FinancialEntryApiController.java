package com.yms.finance.controller;

import java.util.Map;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.response.ApiResponse;
import com.yms._core.security.YmsPrincipal;
import com.yms.finance.dto.FinancialEntryRequest;
import com.yms.finance.dto.FinancialEntryRequest.Filter;
import com.yms.finance.dto.FinancialEntryResponse.Entry;
import com.yms.finance.dto.FinancialEntryResponse.Expense;
import com.yms.finance.dto.FinancialEntryResponse.Page;
import com.yms.finance.dto.FinancialEntryResponse.Revenue;
import com.yms.finance.service.FinancialEntryService;
import com.yms.finance.service.FinancialEntryService.Kind;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** 제작팀 관리자가 작성한 비용과 실제 발생 수익의 장부를 제공한다. */
@RestController
@RequestMapping("/api/workspaces/{workspaceId}")
public class FinancialEntryApiController {
    private final FinancialEntryService entries;

    /** 타입별 재무 응답을 구성할 공통 장부 서비스를 받는다. */
    public FinancialEntryApiController(FinancialEntryService entries) {
        this.entries = entries;
    }

    /** 비용을 직접 귀속 조건과 발생일 순서로 조회한다. */
    @GetMapping("/expenses")
    public ApiResponse<Page<Expense>> listExpenses(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable("workspaceId") @Positive long workspaceId, @RequestParam Map<String, String> query) {
        return ApiResponse.success(entries.list(principal.userId(), workspaceId, Kind.EXPENSE,
                filter(query, Kind.EXPENSE)).map(Entry::expense));
    }

    /** 유효한 발생 금액과 귀속을 기록한다. */
    @PostMapping(path = "/expenses", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<Expense>> createExpense(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable("workspaceId") @Positive long workspaceId, @RequestBody JsonNode body) {
        Entry entry = entries.create(principal.userId(), workspaceId, Kind.EXPENSE,
                FinancialEntryRequest.values(body, Kind.EXPENSE.typeField(), Kind.EXPENSE.types()));
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(entry.expense()));
    }

    /** 현재 버전의 유효한 비용 항목을 수정한다. */
    @PatchMapping(path = "/expenses/{expenseId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<Expense> editExpense(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable("workspaceId") @Positive long workspaceId,
            @PathVariable("expenseId") @Positive long id, @RequestBody JsonNode body) {
        return ApiResponse.success(entries.edit(principal.userId(), workspaceId, Kind.EXPENSE, id,
                FinancialEntryRequest.requiredVersion(body),
                FinancialEntryRequest.values(body, Kind.EXPENSE.typeField(), Kind.EXPENSE.types())).expense());
    }

    /** 비용 항목에 명시적 무효 처리를 기록한다. */
    @PostMapping(path = "/expenses/{expenseId}/void", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<Expense> voidExpense(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable("workspaceId") @Positive long workspaceId,
            @PathVariable("expenseId") @Positive long id, @RequestBody JsonNode body) {
        return ApiResponse.success(entries.markVoided(principal.userId(), workspaceId, Kind.EXPENSE, id,
                FinancialEntryRequest.requiredVersion(body)).expense());
    }

    /** 수익을 직접 귀속 조건과 발생일 순서로 조회한다. */
    @GetMapping("/revenues")
    public ApiResponse<Page<Revenue>> listRevenues(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable("workspaceId") @Positive long workspaceId, @RequestParam Map<String, String> query) {
        return ApiResponse.success(entries.list(principal.userId(), workspaceId, Kind.REVENUE,
                filter(query, Kind.REVENUE)).map(Entry::revenue));
    }

    /** 유효한 발생 금액과 귀속을 기록한다. */
    @PostMapping(path = "/revenues", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<Revenue>> createRevenue(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable("workspaceId") @Positive long workspaceId, @RequestBody JsonNode body) {
        Entry entry = entries.create(principal.userId(), workspaceId, Kind.REVENUE,
                FinancialEntryRequest.values(body, Kind.REVENUE.typeField(), Kind.REVENUE.types()));
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(entry.revenue()));
    }

    /** 현재 버전의 유효한 수익 항목을 수정한다. */
    @PatchMapping(path = "/revenues/{revenueId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<Revenue> editRevenue(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable("workspaceId") @Positive long workspaceId,
            @PathVariable("revenueId") @Positive long id, @RequestBody JsonNode body) {
        return ApiResponse.success(entries.edit(principal.userId(), workspaceId, Kind.REVENUE, id,
                FinancialEntryRequest.requiredVersion(body),
                FinancialEntryRequest.values(body, Kind.REVENUE.typeField(), Kind.REVENUE.types())).revenue());
    }

    /** 수익 항목에 명시적 무효 처리를 기록한다. */
    @PostMapping(path = "/revenues/{revenueId}/void", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<Revenue> voidRevenue(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable("workspaceId") @Positive long workspaceId,
            @PathVariable("revenueId") @Positive long id, @RequestBody JsonNode body) {
        return ApiResponse.success(entries.markVoided(principal.userId(), workspaceId, Kind.REVENUE, id,
                FinancialEntryRequest.requiredVersion(body)).revenue());
    }

    private static Filter filter(Map<String, String> query, Kind kind) {
        Long size = positive(query.get("size"));
        if (size != null && size > 100) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        return Filter.of(query.get("startDate"), query.get("endDate"), query.get(kind.typeField()), kind.types(),
                query.get("scopeType"), positive(query.get("channelId")), positive(query.get("projectGroupId")),
                positive(query.get("projectId")), query.get("status"), number(query.get("page")),
                size == null ? null : size.intValue());
    }

    private static Long positive(String value) {
        Long parsed = number(value);
        if (parsed != null && parsed < 1) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        return parsed;
    }

    private static Long number(String value) {
        if (value == null) {
            return null;
        }
        try {
            return Long.valueOf(value);
        } catch (NumberFormatException exception) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
    }
}
