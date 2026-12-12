package com.yms.task.controller;

import java.util.List;

import com.yms._core.response.ApiResponse;
import com.yms._core.security.YmsPrincipal;
import com.yms.task.dto.TaskTypeDeletionResponse;
import com.yms.task.dto.TaskTypeRequest;
import com.yms.task.dto.TaskTypeResponse;
import com.yms.task.service.TaskTypeService;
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

/** 제작팀의 작업 종류를 조회하고 관리하는 API다. */
@RestController
@RequestMapping("/api/workspaces/{workspaceId}/task-types")
public class TaskTypeApiController {
    private final TaskTypeService types;

    /** 작업 종류의 조회와 변경을 처리하는 서비스를 연결한다. */
    public TaskTypeApiController(TaskTypeService types) {
        this.types = types;
    }

    /** 활성 여부 조건에 따라 제작팀의 작업 종류를 조회한다. */
    @GetMapping
    public ApiResponse<List<TaskTypeResponse>> list(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable long workspaceId, @RequestParam(required = false) String activeOnly) {
        return ApiResponse.success(types.list(principal.userId(), workspaceId, activeOnly));
    }

    /** 현재 제작팀의 작업 종류를 활성 상태로 등록한다. */
    @PostMapping
    public ResponseEntity<ApiResponse<TaskTypeResponse>> create(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable long workspaceId, @RequestBody TaskTypeRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(types.create(principal.userId(), workspaceId, request)));
    }

    /** 작업 종류에서 요청한 이름과 활성 상태만 변경한다. */
    @PatchMapping("/{taskTypeId}")
    public ApiResponse<TaskTypeResponse> update(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable long workspaceId, @PathVariable long taskTypeId, @RequestBody TaskTypeRequest request) {
        return ApiResponse.success(types.update(principal.userId(), workspaceId, taskTypeId, request));
    }

    /** 기존 업무에서 쓰이지 않는 작업 종류를 삭제한다. */
    @DeleteMapping("/{taskTypeId}")
    public ApiResponse<TaskTypeDeletionResponse> delete(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable long workspaceId, @PathVariable long taskTypeId) {
        return ApiResponse.success(types.delete(principal.userId(), workspaceId, taskTypeId));
    }
}
