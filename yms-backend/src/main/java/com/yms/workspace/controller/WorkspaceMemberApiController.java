package com.yms.workspace.controller;

import com.yms._core.response.ApiResponse;
import com.yms._core.security.YmsPrincipal;
import com.yms.workspace.dto.WorkspaceDepartureImpact;
import com.yms.workspace.dto.WorkspaceMemberFilter;
import com.yms.workspace.dto.WorkspaceMemberPage;
import com.yms.workspace.dto.WorkspaceMemberView;
import com.yms.workspace.dto.WorkspaceRoleRequest;
import com.yms.workspace.service.WorkspaceMembershipService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 제작팀 멤버 관리 및 사용자 본인의 탈퇴 API입니다. */
@RestController
@RequestMapping("/api/workspaces/{workspaceId}/members")
public class WorkspaceMemberApiController {
    private final WorkspaceMembershipService members;

    /** 멤버십 조회 및 변경 서비스를 받습니다. */
    public WorkspaceMemberApiController(WorkspaceMembershipService members) {
        this.members = members;
    }

    /** 관리 권한으로 전체 필터를 적용한 멤버 페이지를 조회합니다. */
    @GetMapping
    public ApiResponse<WorkspaceMemberPage> list(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable("workspaceId") @Positive long workspaceId,
            @RequestParam(name = "status", required = false) String status,
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "professionalRole", required = false) String professionalRole,
            @RequestParam(name = "workspaceRole", required = false) String workspaceRole,
            @RequestParam(name = "workspaceMemberId", required = false) String workspaceMemberId,
            @RequestParam(name = "page", required = false) String page,
            @RequestParam(name = "size", required = false) String size) {
        WorkspaceMemberFilter filter = WorkspaceMemberFilter.parse(status, keyword, professionalRole, workspaceRole,
                workspaceMemberId, page, size);
        return ApiResponse.success(members.list(principal.userId(), workspaceId, filter));
    }

    /** 소유권 및 담당 업무를 포함한 제외·탈퇴 영향을 조회합니다. */
    @GetMapping("/{workspaceMemberId}/departure-impact")
    public ApiResponse<WorkspaceDepartureImpact> impact(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable("workspaceId") @Positive long workspaceId,
            @PathVariable("workspaceMemberId") @Positive long workspaceMemberId) {
        return ApiResponse.success(members.impact(principal.userId(), workspaceId, workspaceMemberId));
    }

    /** 활성 OWNER 권한으로 대상 멤버의 조직 권한을 변경합니다. */
    @PatchMapping(path = "/{workspaceMemberId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<WorkspaceMemberView> changeRole(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable("workspaceId") @Positive long workspaceId,
            @PathVariable("workspaceMemberId") @Positive long workspaceMemberId,
            @Valid @RequestBody WorkspaceRoleRequest request) {
        return ApiResponse.success(members.changeRole(principal.userId(), workspaceId, workspaceMemberId,
                request.workspaceRole()));
    }

    /** 제외 권한과 프로젝트 소유권 제한을 확인해 다른 멤버를 제외합니다. */
    @DeleteMapping("/{workspaceMemberId}")
    public ApiResponse<WorkspaceMemberView> remove(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable("workspaceId") @Positive long workspaceId,
            @PathVariable("workspaceMemberId") @Positive long workspaceMemberId) {
        return ApiResponse.success(members.remove(principal.userId(), workspaceId, workspaceMemberId));
    }

    /** 현재 사용자의 제작팀 및 프로젝트 참여를 종료합니다. */
    @DeleteMapping("/me")
    public ApiResponse<WorkspaceMemberView> leave(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable("workspaceId") @Positive long workspaceId) {
        return ApiResponse.success(members.leave(principal.userId(), workspaceId));
    }
}
