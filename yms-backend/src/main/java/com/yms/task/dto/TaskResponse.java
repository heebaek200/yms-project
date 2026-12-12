package com.yms.task.dto;

import java.time.Instant;
import java.time.LocalDate;

import com.fasterxml.jackson.annotation.JsonInclude;

/** 권한에 맞춰 대상 작업의 상태, 담당자와 사용 가능한 액션을 반환한다. */
public record TaskResponse(long taskId, long workspaceId, long projectId, long taskTypeId,
                           long assigneeProjectMemberId, long assigneeWorkspaceMemberId, long assigneeUserId,
                           String taskTypeName, String assigneeName, String content, String deletedByName,
                           String latestRejectionReason, LocalDate startDate, LocalDate endDate, Instant createdAt,
                           Instant completedAt, Instant deletedAt,
                           @JsonInclude(JsonInclude.Include.NON_NULL) String workerAmount,
                           String status, long version, boolean settled, String assigneeIssue,
                           boolean canEdit, boolean canDelete, boolean canRestore, boolean canChangeStatus) {
}
