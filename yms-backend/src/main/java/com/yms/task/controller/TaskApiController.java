package com.yms.task.controller;

import java.util.List;

import com.yms._core.response.ApiResponse;
import com.yms._core.security.YmsPrincipal;
import com.yms.task.dto.TaskCriteria;
import com.yms.task.dto.TaskDetailsRequest;
import com.yms.task.dto.TaskHistoryResponse;
import com.yms.task.dto.TaskMutationResponse;
import com.yms.task.dto.TaskPage;
import com.yms.task.dto.TaskResponse;
import com.yms.task.dto.TaskStatusRequest;
import com.yms.task.dto.TaskVersionRequest;
import com.yms.task.service.TaskReadService;
import com.yms.task.service.TaskWriteService;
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

/** 프로젝트의 세부 작업과 이력을 읽고 작성하는 API다. */
@RestController
@RequestMapping("/api/projects/{projectId}/tasks")
public class TaskApiController {
    private final TaskReadService reads;
    private final TaskWriteService writes;

    /** 작업 조회와 변경의 트랜잭션 서비스를 연결한다. */
    public TaskApiController(TaskReadService reads, TaskWriteService writes) {
        this.reads = reads;
        this.writes = writes;
    }

    /** 권한 범위와 요청한 필터에 맞는 작업 페이지를 반환한다. */
    @GetMapping
    public ApiResponse<TaskPage> list(@AuthenticationPrincipal YmsPrincipal principal,
            @Positive @PathVariable long projectId, @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String taskTypeId,
            @RequestParam(required = false) String assigneeProjectMemberId,
            @RequestParam(required = false) String status, @RequestParam(required = false) String mineOnly,
            @RequestParam(required = false) String deletedState, @RequestParam(required = false) String anchorTaskId,
            @RequestParam(required = false) String page, @RequestParam(required = false) String size) {
        TaskCriteria criteria = TaskCriteria.parse(keyword, taskTypeId, assigneeProjectMemberId, status, mineOnly,
                deletedState, anchorTaskId, page, size);
        return ApiResponse.success(reads.list(principal.userId(), projectId, criteria));
    }

    /** 직접 열 수 있는 작업 한 건을 삭제 여부와 관계없이 반환한다. */
    @GetMapping("/{taskId}")
    public ApiResponse<TaskResponse> detail(@AuthenticationPrincipal YmsPrincipal principal,
            @Positive @PathVariable long projectId, @Positive @PathVariable long taskId) {
        return ApiResponse.success(reads.detail(principal.userId(), projectId, taskId));
    }

    /** 작업 종류와 담당자를 지정해 대기 상태의 작업을 등록한다. */
    @PostMapping
    public ResponseEntity<ApiResponse<TaskMutationResponse>> create(@AuthenticationPrincipal YmsPrincipal principal,
            @Positive @PathVariable long projectId, @RequestBody TaskDetailsRequest input) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(writes.create(principal.userId(), projectId, input)));
    }

    /** 버전이 일치하는 작업에서 요청된 업무 정보만 수정한다. */
    @PatchMapping("/{taskId}")
    public ApiResponse<TaskMutationResponse> update(@AuthenticationPrincipal YmsPrincipal principal,
            @Positive @PathVariable long projectId, @Positive @PathVariable long taskId,
            @RequestBody TaskDetailsRequest input) {
        return ApiResponse.success(writes.update(principal.userId(), projectId, taskId, input));
    }

    /** 업무 규칙이 허용하는 다음 상태로 작업을 변경한다. */
    @PatchMapping("/{taskId}/status")
    public ApiResponse<TaskMutationResponse> status(@AuthenticationPrincipal YmsPrincipal principal,
            @Positive @PathVariable long projectId, @Positive @PathVariable long taskId,
            @RequestBody TaskStatusRequest input) {
        return ApiResponse.success(writes.status(principal.userId(), projectId, taskId, input));
    }

    /** 현재 작업을 이력과 참조를 보존한 채 논리 삭제한다. */
    @DeleteMapping("/{taskId}")
    public ApiResponse<TaskResponse> delete(@AuthenticationPrincipal YmsPrincipal principal,
            @Positive @PathVariable long projectId, @Positive @PathVariable long taskId,
            @RequestBody TaskVersionRequest input) {
        return ApiResponse.success(writes.delete(principal.userId(), projectId, taskId, input));
    }

    /** 삭제된 작업을 기존 업무 속성을 유지하여 복원한다. */
    @PostMapping("/{taskId}/restore")
    public ApiResponse<TaskResponse> restore(@AuthenticationPrincipal YmsPrincipal principal,
            @Positive @PathVariable long projectId, @Positive @PathVariable long taskId,
            @RequestBody TaskVersionRequest input) {
        return ApiResponse.success(writes.restore(principal.userId(), projectId, taskId, input));
    }

    /** 현재 작업의 변경 이력을 공개 권한에 맞춰 조회한다. */
    @GetMapping("/{taskId}/histories")
    public ApiResponse<List<TaskHistoryResponse>> histories(@AuthenticationPrincipal YmsPrincipal principal,
            @Positive @PathVariable long projectId, @Positive @PathVariable long taskId) {
        return ApiResponse.success(reads.histories(principal.userId(), projectId, taskId));
    }
}
