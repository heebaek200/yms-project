package com.yms.workspace.controller;

import java.util.List;

import com.yms._core.response.ApiResponse;
import com.yms._core.security.YmsPrincipal;
import com.yms.workspace.dto.WorkspaceDetail;
import com.yms.workspace.dto.WorkspaceListItem;
import com.yms.workspace.dto.WorkspaceRequest;
import com.yms.workspace.service.WorkspaceService;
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
import org.springframework.web.bind.annotation.RestController;

/** 현재 사용자가 참여하거나 개설하는 제작팀의 설정 API입니다. */
@RestController
@RequestMapping("/api/workspaces")
public class WorkspaceApiController {
    private final WorkspaceService workspaces;

    /** 제작팀의 접근 검증과 설정 변경 서비스를 받습니다. */
    public WorkspaceApiController(WorkspaceService workspaces) {
        this.workspaces = workspaces;
    }

    /** 현재 활성 멤버십과 자신의 프로젝트 참여 건수를 조회합니다. */
    @GetMapping
    public ApiResponse<List<WorkspaceListItem>> list(@AuthenticationPrincipal YmsPrincipal principal) {
        return ApiResponse.success(workspaces.list(principal.userId()));
    }

    /** 새 제작팀에 최초 OWNER와 기본 작업 종류를 등록합니다. */
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<WorkspaceListItem>> create(@AuthenticationPrincipal YmsPrincipal principal,
            @RequestBody WorkspaceRequest request) {
        WorkspaceListItem created = workspaces.create(principal.userId(), request.validatedName(true),
                request.validatedDescription());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(created));
    }

    /** 접근 권한이 있는 제작팀의 설정과 자신의 멤버십을 조회합니다. */
    @GetMapping("/{workspaceId}")
    public ApiResponse<WorkspaceDetail> get(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable("workspaceId") @Positive long workspaceId) {
        return ApiResponse.success(workspaces.get(principal.userId(), workspaceId));
    }

    /** 활성 관리자 권한으로 제출한 제작팀 설정을 변경합니다. */
    @PatchMapping(path = "/{workspaceId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<WorkspaceDetail> edit(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable("workspaceId") @Positive long workspaceId, @RequestBody WorkspaceRequest request) {
        request.requireChanges();
        return ApiResponse.success(workspaces.edit(principal.userId(), workspaceId, request.validatedName(false),
                request.description() != null, request.validatedDescription()));
    }
}
