package com.yms.project.controller;

import com.yms._core.response.ApiResponse;
import com.yms._core.response.PageResponse;
import com.yms._core.security.YmsPrincipal;
import com.yms.project.dto.ProjectRequests;
import com.yms.project.dto.ProjectRequests.Create;
import com.yms.project.dto.ProjectRequests.Delete;
import com.yms.project.dto.ProjectRequests.Update;
import com.yms.project.dto.ProjectRequests.Version;
import com.yms.project.dto.ProjectViews.Deleted;
import com.yms.project.dto.ProjectViews.Detail;
import com.yms.project.dto.ProjectViews.FilterOptions;
import com.yms.project.dto.ProjectViews.ListItem;
import com.yms.project.service.ProjectCommandService;
import com.yms.project.service.ProjectReadService;
import com.yms.project.service.ProjectReadService.ListQuery;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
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

/** 제작팀에서 접근할 수 있는 프로젝트 조회와 상태 변경 API입니다. */
@RestController
@RequestMapping("/api")
public class ProjectApiController {
    private final ProjectReadService projects;
    private final ProjectCommandService commands;

    /** 프로젝트의 읽기 및 쓰기 업무 서비스를 연결합니다. */
    public ProjectApiController(ProjectReadService projects, ProjectCommandService commands) {
        this.projects = projects;
        this.commands = commands;
    }

    /** 접근 가능한 프로젝트의 검색 결과를 실제 페이지로 보정하여 반환합니다. */
    @GetMapping("/workspaces/{workspaceId}/projects")
    public ApiResponse<PageResponse<ListItem>> list(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable @Positive long workspaceId, @RequestParam(required = false) String status,
            @RequestParam(required = false) String channelId, @RequestParam(required = false) String projectGroupId,
            @RequestParam(required = false) String group, @RequestParam(required = false) String participation,
            @RequestParam(required = false) String view, @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String page, @RequestParam(required = false) String size) {
        return ApiResponse.success(projects.list(principal.userId(), workspaceId,
                new ListQuery(status, channelId, projectGroupId, group, participation, view, keyword, page, size)));
    }

    /** 프로젝트 목록 검색에 사용할 수 있는 프로젝트 그룹을 반환합니다. */
    @GetMapping("/workspaces/{workspaceId}/projects/filter-options")
    public ApiResponse<FilterOptions> filterOptions(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable @Positive long workspaceId) {
        return ApiResponse.success(projects.filterOptions(principal.userId(), workspaceId));
    }

    /** 제작팀 멤버가 처음 만들고 소유하는 프로젝트를 저장합니다. */
    @PostMapping("/workspaces/{workspaceId}/projects")
    public ResponseEntity<ApiResponse<Detail>> create(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable @Positive long workspaceId, @RequestBody Create request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(commands.create(principal.userId(), workspaceId, request)));
    }

    /** 접근이 허용된 프로젝트의 정보와 결과물을 조회합니다. */
    @GetMapping("/projects/{projectId}")
    public ApiResponse<Detail> detail(@AuthenticationPrincipal YmsPrincipal principal, @PathVariable @Positive long projectId) {
        return ApiResponse.success(projects.detail(principal.userId(), projectId));
    }

    /** 최신 버전인 경우 요청에 포함된 필드만 변경합니다. */
    @PatchMapping("/projects/{projectId}")
    public ApiResponse<Detail> update(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable @Positive long projectId, @RequestBody Update request) {
        return ApiResponse.success(commands.update(principal.userId(), projectId, request));
    }

    /** 완료 또는 취소 프로젝트를 보관합니다. */
    @PostMapping("/projects/{projectId}/archive")
    public ApiResponse<Detail> archive(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable @Positive long projectId, @RequestBody Version request) {
        return ApiResponse.success(commands.archive(principal.userId(), projectId,
                ProjectRequests.version(request.expectedVersion()), true));
    }

    /** 기존에 보관된 프로젝트를 일반 목록으로 복원합니다. */
    @DeleteMapping("/projects/{projectId}/archive")
    public ApiResponse<Detail> restore(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable @Positive long projectId, @RequestBody Version request) {
        return ApiResponse.success(commands.archive(principal.userId(), projectId,
                ProjectRequests.version(request.expectedVersion()), false));
    }

    /** 재지정할 대표가 있는지 확인한 뒤 이력을 보존하며 논리 삭제합니다. */
    @DeleteMapping("/projects/{projectId}")
    public ApiResponse<Deleted> delete(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable @Positive long projectId, @RequestBody Delete request) {
        return ApiResponse.success(commands.delete(principal.userId(), projectId, request));
    }
}
