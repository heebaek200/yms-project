package com.yms.task.service;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.task.dto.TaskCriteria;
import com.yms.task.dto.TaskFieldChange;
import com.yms.task.dto.TaskHistoryResponse;
import com.yms.task.dto.TaskHistoryResponse.ChangedField;
import com.yms.task.dto.TaskPage;
import com.yms.task.dto.TaskResponse;
import com.yms.task.entity.ProjectTask;
import com.yms.task.entity.ProjectTaskHistory;
import com.yms.task.repository.TaskQueries;
import com.yms.task.repository.TaskQueries.HistoryRow;
import com.yms.task.repository.TaskQueries.TaskRow;
import com.yms.task.repository.TaskQueries.TaskWindow;
import com.yms.task.service.TaskProjectAccess.Scope;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** 작업 목록과 이력을 조회하며 현재 참여 권한에 따라 금액 노출을 달리한다. */
@Service
public class TaskReadService {
    private static final String TYPE_FIELD = "taskTypeId";
    private static final String ASSIGNEE_FIELD = "assigneeProjectMemberId";
    private static final String AMOUNT_FIELD = "workerAmount";

    private final TaskProjectAccess permissions;
    private final TaskQueries queries;
    private final JsonMapper json;

    /** 프로젝트 권한, 작업 조회와 변경 이력 디코딩을 연결한다. */
    public TaskReadService(TaskProjectAccess permissions, TaskQueries queries, JsonMapper json) {
        this.permissions = permissions;
        this.queries = queries;
        this.json = json;
    }

    /** 적용한 필터와 직접 이동 여부를 포함한 작업 페이지를 반환한다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public TaskPage list(long userId, long projectId, TaskCriteria criteria) {
        Scope scope = permissions.read(projectId, userId);
        TaskWindow page = queries.page(projectId, userId, criteria);
        Set<Long> ids = page.rows().stream().map(row -> row.task().getProjectTaskId()).collect(Collectors.toSet());
        Set<Long> settled = queries.settled(ids);
        Map<Long, String> rejections = queries.latestRejections(ids);
        List<TaskResponse> items = page.rows().stream().map(row -> response(scope, row,
                settled.contains(row.task().getProjectTaskId()), rejections.get(row.task().getProjectTaskId())))
                .toList();
        return new TaskPage(items, page.page(), page.size(), page.total(), page.totalPages(), page.overridden(),
                page.anchor());
    }

    /** 조회할 수 있는 대상 작업 한 건만 반환하고 권한이 없는 작업의 존재를 숨긴다. */
    @Transactional(readOnly = true)
    public TaskResponse detail(long userId, long projectId, long taskId) {
        return current(readSingleScope(projectId, userId), taskId);
    }

    /** 작업 이력의 참조 ID는 현재 이름으로 바꾸고 공개할 수 있는 변경만 반환한다. */
    @Transactional(readOnly = true)
    public List<TaskHistoryResponse> histories(long userId, long projectId, long taskId) {
        Scope scope = readSingleScope(projectId, userId);
        TaskRow row = row(scope, taskId);
        boolean includeAmount = showAmount(scope, row);
        List<DecodedHistory> histories = queries.histories(taskId).stream().map(this::decode).toList();
        Set<Long> typeIds = new HashSet<>();
        Set<Long> assigneeIds = new HashSet<>();
        for (DecodedHistory history : histories) {
            for (TaskFieldChange change : history.changes()) {
                if (TYPE_FIELD.equals(change.field())) {
                    addReferences(typeIds, change);
                } else if (ASSIGNEE_FIELD.equals(change.field())) {
                    addReferences(assigneeIds, change);
                }
            }
        }
        Map<Long, String> types = queries.typeNames(typeIds);
        Map<Long, String> assignees = queries.assigneeNames(assigneeIds);
        return histories.stream().map(history -> historyResponse(history, includeAmount, types, assignees)).toList();
    }

    TaskResponse current(Scope scope, long taskId) {
        TaskRow row = row(scope, taskId);
        Set<Long> ids = Set.of(taskId);
        return response(scope, row, queries.settled(ids).contains(taskId), queries.latestRejections(ids).get(taskId));
    }

    private Scope readSingleScope(long projectId, long userId) {
        try {
            return permissions.read(projectId, userId);
        } catch (ApiException exception) {
            if (exception.code() == ApiErrorCode.PROJECT_NOT_FOUND
                    || exception.code() == ApiErrorCode.FORBIDDEN_PROJECT_ACCESS) {
                throw taskNotFound();
            }
            throw exception;
        }
    }

    private TaskRow row(Scope scope, long taskId) {
        return queries.detail(scope.project().getProjectId(), taskId).orElseThrow(TaskReadService::taskNotFound);
    }

    private static TaskResponse response(Scope scope, TaskRow row, boolean settled, String rejection) {
        ProjectTask task = row.task();
        boolean archived = scope.project().getArchivedAt() != null;
        boolean deleted = task.getDeletedAt() != null;
        boolean writable = scope.editor() && !archived && !settled;
        String assigneeIssue = issue(row.participantActive(), row.participantPermission(), row.membershipStatus());
        boolean ordinarilyEditable = "WAITING".equals(task.getStatus()) || "PROGRESS".equals(task.getStatus());
        return new TaskResponse(task.getProjectTaskId(), scope.project().getWorkspaceId(), task.getProjectId(),
                task.getTaskTypeId(), task.getAssigneeProjectMemberId(), row.assigneeWorkspaceMemberId(),
                row.assigneeUserId(), row.taskTypeName(), row.assigneeName(), task.getContent(), row.deletedByName(),
                rejection, task.getStartDate(), task.getEndDate(), task.getCreatedAt(), task.getCompletedAt(),
                task.getDeletedAt(), showAmount(scope, row) ? task.getWorkerAmount().toPlainString() : null,
                task.getStatus(), task.getVersion(), settled, assigneeIssue, writable && !deleted && ordinarilyEditable,
                writable && !deleted, writable && deleted, writable && !deleted && "NONE".equals(assigneeIssue));
    }

    static String issue(boolean activeParticipant, String permission, String membershipStatus) {
        if (!activeParticipant || !"ACTIVE".equals(membershipStatus)) {
            return "INACTIVE";
        }
        return "EDIT".equals(permission) ? "NONE" : "PERMISSION";
    }

    private static boolean showAmount(Scope scope, TaskRow row) {
        return scope.editor() || row.assigneeUserId().equals(scope.actor().getUserId());
    }

    private DecodedHistory decode(HistoryRow row) {
        String fields = row.history().getChangedFields();
        List<TaskFieldChange> decoded = fields == null ? List.of() : json.readValue(fields, new TypeReference<>() { });
        return new DecodedHistory(row, decoded);
    }

    private static TaskHistoryResponse historyResponse(DecodedHistory decoded, boolean includeAmount,
            Map<Long, String> types, Map<Long, String> assignees) {
        ProjectTaskHistory history = decoded.row().history();
        List<ChangedField> changes = decoded.changes().stream()
                .filter(change -> includeAmount || !AMOUNT_FIELD.equals(change.field()))
                .map(change -> toVisibleChange(change, types, assignees)).toList();
        return new TaskHistoryResponse(history.getProjectTaskHistoryId(), history.getEventType(),
                history.getFromStatus(), history.getToStatus(), history.getRejectionReason(), decoded.row().actorName(),
                history.getProcessedAt(), changes);
    }

    private static ChangedField toVisibleChange(TaskFieldChange change, Map<Long, String> types,
            Map<Long, String> assignees) {
        String before = change.previousValue();
        String after = change.nextValue();
        String label = switch (change.field()) {
            case TYPE_FIELD -> "작업 종류";
            case ASSIGNEE_FIELD -> "담당자";
            case AMOUNT_FIELD -> "작업자 지급 예정 금액";
            case "startDate" -> "시작일";
            case "endDate" -> "종료일";
            case "content" -> "작업 내용";
            default -> change.field();
        };
        if (TYPE_FIELD.equals(change.field())) {
            before = reference(types, before, "알 수 없는 작업 종류");
            after = reference(types, after, "알 수 없는 작업 종류");
        } else if (ASSIGNEE_FIELD.equals(change.field())) {
            before = reference(assignees, before, "알 수 없는 사용자");
            after = reference(assignees, after, "알 수 없는 사용자");
        }
        return new ChangedField(change.field(), label, before, after);
    }

    private static String reference(Map<Long, String> values, String key, String fallback) {
        return key == null ? null : values.getOrDefault(Long.valueOf(key), fallback);
    }

    private static void addReferences(Set<Long> destination, TaskFieldChange change) {
        if (change.previousValue() != null) {
            destination.add(Long.valueOf(change.previousValue()));
        }
        if (change.nextValue() != null) {
            destination.add(Long.valueOf(change.nextValue()));
        }
    }

    private static ApiException taskNotFound() {
        return new ApiException(ApiErrorCode.TASK_NOT_FOUND);
    }

    private record DecodedHistory(HistoryRow row, List<TaskFieldChange> changes) {
    }
}
