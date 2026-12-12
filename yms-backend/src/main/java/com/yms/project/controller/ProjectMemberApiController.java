package com.yms.project.controller;

import java.util.List;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.response.ApiResponse;
import com.yms._core.security.YmsPrincipal;
import com.yms.project.dto.ProjectMemberAdded;
import com.yms.project.dto.ProjectMemberCandidate;
import com.yms.project.dto.ProjectMemberHistoryItem;
import com.yms.project.dto.ProjectMemberRequests.Add;
import com.yms.project.dto.ProjectMemberRequests.Permission;
import com.yms.project.dto.ProjectMemberRequests.Transfer;
import com.yms.project.dto.ProjectMembersView;
import com.yms.project.service.ProjectMembershipService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 프로젝트의 참여자 조회, 변경, 소유권 이전 API입니다. */
@RestController
@RequestMapping("/api/projects/{projectId}")
public class ProjectMemberApiController {
    private final ProjectMembershipService membership;

    /** 프로젝트 권한 검증 및 멤버 변경 서비스를 받습니다. */
    public ProjectMemberApiController(ProjectMembershipService membership) {
        this.membership = membership;
    }

    /** 요청한 활동 상태 및 권한으로 참여자 목록을 필터링합니다. */
    @GetMapping("/members")
    public ApiResponse<ProjectMembersView> list(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable("projectId") @Positive long projectId,
            @RequestParam(name = "active", required = false) String active,
            @RequestParam(name = "permissionLevel", required = false) String permission) {
        if (permission != null && !"EDIT".equals(permission) && !"VIEW".equals(permission)) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        return ApiResponse.success(membership.list(principal.userId(), projectId, activeFilter(active), permission));
    }

    /** 프로젝트에 신규 추가나 재참여 가능한 제작팀 멤버를 조회합니다. */
    @GetMapping("/member-candidates")
    public ApiResponse<List<ProjectMemberCandidate>> candidates(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable("projectId") @Positive long projectId) {
        return ApiResponse.success(membership.candidates(principal.userId(), projectId));
    }

    /** 프로젝트 참여와 소유권 변경의 감사 이력을 조회합니다. */
    @GetMapping("/members/{projectMemberId}/histories")
    public ApiResponse<List<ProjectMemberHistoryItem>> histories(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable("projectId") @Positive long projectId,
            @PathVariable("projectMemberId") @Positive long projectMemberId) {
        return ApiResponse.success(membership.histories(principal.userId(), projectId, projectMemberId));
    }

    /** 요청한 모든 제작팀 멤버를 한 번에 신규 참여 또는 재참여로 처리합니다. */
    @PostMapping(path = "/members", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<ProjectMemberAdded>> add(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable("projectId") @Positive long projectId, @Valid @RequestBody Add request) {
        ProjectMemberAdded result = membership.add(principal.userId(), projectId, request.validatedMemberIds(),
                request.permissionLevel());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(result));
    }

    /** 활성 참여자의 편집 또는 조회 권한을 갱신합니다. */
    @PatchMapping(path = "/members/{projectMemberId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<ProjectMembersView> edit(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable("projectId") @Positive long projectId,
            @PathVariable("projectMemberId") @Positive long projectMemberId, @Valid @RequestBody Permission request) {
        return ApiResponse.success(membership.changePermission(principal.userId(), projectId, projectMemberId,
                request.permissionLevel()));
    }

    /** 소유자가 아닌 활성 참여자의 프로젝트 접근을 종료합니다. */
    @DeleteMapping("/members/{projectMemberId}")
    public ApiResponse<ProjectMembersView> remove(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable("projectId") @Positive long projectId,
            @PathVariable("projectMemberId") @Positive long projectMemberId) {
        return ApiResponse.success(membership.remove(principal.userId(), projectId, projectMemberId));
    }

    /** 기대 버전과 대상 자격을 확인하고 프로젝트 소유권을 이전합니다. */
    @PostMapping(path = "/transfer-owner", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<ProjectMembersView> transfer(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable("projectId") @Positive long projectId, @RequestBody Transfer request) {
        return ApiResponse.success(membership.transfer(principal.userId(), projectId, request.validatedMemberId(),
                request.validatedVersion()));
    }

    private static Boolean activeFilter(String value) {
        if (value == null) {
            return null;
        }
        if ("true".equalsIgnoreCase(value)) {
            return true;
        }
        if ("false".equalsIgnoreCase(value)) {
            return false;
        }
        throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
    }
}
