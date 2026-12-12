package com.yms.task.service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.validation.ApiInput;
import com.yms.notification.service.NotificationService;
import com.yms.project.entity.ProjectMember;
import com.yms.task.dto.TaskDetailsRequest;
import com.yms.task.dto.TaskFieldChange;
import com.yms.task.dto.TaskMutationResponse;
import com.yms.task.dto.TaskResponse;
import com.yms.task.dto.TaskStatusRequest;
import com.yms.task.dto.TaskVersionRequest;
import com.yms.task.entity.ProjectTask;
import com.yms.task.entity.ProjectTaskHistory;
import com.yms.task.entity.TaskType;
import com.yms.task.repository.ProjectTaskHistoryRepository;
import com.yms.task.repository.ProjectTaskRepository;
import com.yms.task.repository.TaskQueries;
import com.yms.task.repository.TaskTypeRepository;
import com.yms.task.service.TaskProjectAccess.Scope;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** 작업 쓰기, 이력과 수신자 알림을 하나의 트랜잭션에서 처리한다. */
@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
public class TaskWriteService {
    private final TaskProjectAccess permissions;
    private final ProjectTaskRepository tasks;
    private final ProjectTaskHistoryRepository histories;
    private final TaskTypeRepository types;
    private final TaskQueries queries;
    private final TaskReadService reads;
    private final NotificationService notifications;
    private final JsonMapper json;
    private final Clock clock;

    /** 업무 쓰기, 결과 조회와 커밋 후 알림을 연결한다. */
    public TaskWriteService(TaskProjectAccess permissions, ProjectTaskRepository tasks,
            ProjectTaskHistoryRepository histories, TaskTypeRepository types, TaskQueries queries,
            TaskReadService reads, NotificationService notifications, JsonMapper json, Clock clock) {
        this.permissions = permissions;
        this.tasks = tasks;
        this.histories = histories;
        this.types = types;
        this.queries = queries;
        this.reads = reads;
        this.notifications = notifications;
        this.json = json;
        this.clock = clock;
    }

    /** 활성 작업 종류와 배정 자격을 확인한 후 새 작업을 등록한다. */
    public TaskMutationResponse create(long userId, long projectId, TaskDetailsRequest request) {
        TaskValues values = TaskValues.from(request, null);
        Scope scope = permissions.lockForWrite(projectId, userId, List.of(values.assigneeId()));
        ProjectMember assignee = activeAssignee(scope, values.assigneeId());
        requireActiveType(scope, values.taskTypeId());
        ProjectTask task = tasks.save(ProjectTask.create(projectId, values.taskTypeId(), values.assigneeId(),
                values.content(), values.startDate(), values.endDate(), values.workerAmount(), actor(scope), now()));
        record(scope, task, "CREATED", null, task.getStatus(), null, List.of());
        notify(scope, task, assignee.getWorkspaceMember().getUserId(), "새 작업이 배정되었습니다.");
        return outcome(scope, task, true, false);
    }

    /** 버전과 업무 상태를 검사하여 실제로 달라진 필드만 변경한다. */
    public TaskMutationResponse update(long userId, long projectId, long taskId, TaskDetailsRequest request) {
        long version = TaskValues.version(request.expectedVersion());
        Long requestedAssignee = request.assigneeProjectMemberId() == null ? null
                : TaskValues.identifier(request.assigneeProjectMemberId());
        LockedTask locked = lockTask(userId, projectId, taskId, requestedAssignee, version);
        Scope scope = locked.scope();
        ProjectTask task = locked.task();
        requireDeletionState(task, false);
        if (!"WAITING".equals(task.getStatus()) && !"PROGRESS".equals(task.getStatus())) {
            throw new ApiException(ApiErrorCode.INVALID_RESOURCE_STATE);
        }
        TaskValues values = TaskValues.from(request, task);
        if (values.taskTypeId() != task.getTaskTypeId()) {
            requireActiveType(scope, values.taskTypeId());
        }
        if (requestedAssignee != null) {
            activeAssignee(scope, requestedAssignee);
        }
        List<TaskFieldChange> changes = changes(task, values);
        if (changes.isEmpty()) {
            return outcome(scope, task, true, false);
        }
        long previousAssignee = task.getAssigneeProjectMemberId();
        task.changeDetails(values.taskTypeId(), values.assigneeId(), values.content(), values.startDate(),
                values.endDate(), values.workerAmount(), actor(scope), now());
        record(scope, task, "UPDATED", null, null, null, changes);
        if (values.assigneeId() != previousAssignee) {
            notify(scope, task, assignedUser(scope, previousAssignee), "작업 배정이 해제되었습니다.");
            notify(scope, task, assignedUser(scope, values.assigneeId()), "작업이 배정되었습니다.");
        }
        return outcome(scope, task, true, false);
    }

    /** 승인된 상태 전이만 저장하며 반려 사유와 완료 시각을 함께 관리한다. */
    public TaskMutationResponse status(long userId, long projectId, long taskId, TaskStatusRequest request) {
        long version = TaskValues.version(request.expectedVersion());
        String next = TaskValues.status(request.status());
        String reason = ApiInput.optionalText(request.rejectionReason(), 500);
        LockedTask locked = lockTask(userId, projectId, taskId, null, version);
        Scope scope = locked.scope();
        ProjectTask task = locked.task();
        requireDeletionState(task, false);
        activeAssignee(scope, task.getAssigneeProjectMemberId());
        String previous = task.getStatus();
        boolean rejected = "REVIEW".equals(previous) && "PROGRESS".equals(next);
        if (!transitionAllowed(previous, next)) {
            throw new ApiException(ApiErrorCode.INVALID_TASK_STATUS_TRANSITION);
        }
        if (rejected && reason == null) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        task.changeStatus(next, actor(scope), now());
        record(scope, task, rejected ? "REJECTED" : "STATUS_CHANGED", previous, next,
                rejected ? reason : null, List.of());
        long assignee = assignedUser(scope, task.getAssigneeProjectMemberId());
        if (rejected) {
            notify(scope, task, assignee, "작업 검수가 반려되었습니다.");
        } else if ("COMPLETED".equals(next)) {
            notify(scope, task, assignee, "작업이 완료되었습니다.");
        } else if ("PROGRESS".equals(previous) && "REVIEW".equals(next)) {
            notify(scope, task, scope.project().getOwnerMember().getUserId(), "작업 검수가 요청되었습니다.");
        }
        boolean offerUpload = "COMPLETED".equals(next)
                && !Set.of("UPLOADED", "CANCELLED").contains(scope.project().getStatus())
                && !tasks.existsByProjectIdAndProjectTaskIdNotAndDeletedAtIsNullAndStatusNot(projectId, taskId,
                        "COMPLETED");
        return outcome(scope, task, false, offerUpload);
    }

    /** 작업을 논리 삭제하며 이전 배정 및 정산의 참조를 유지한다. */
    public TaskResponse delete(long userId, long projectId, long taskId, TaskVersionRequest request) {
        LockedTask locked = lockTask(userId, projectId, taskId, null, TaskValues.version(request.expectedVersion()));
        Scope scope = locked.scope();
        ProjectTask task = locked.task();
        requireDeletionState(task, false);
        task.remove(actor(scope), now());
        record(scope, task, "DELETED", null, null, null, List.of());
        notify(scope, task, assignedUser(scope, task.getAssigneeProjectMemberId()), "작업이 삭제되었습니다.");
        return outcome(scope, task, false, false).task();
    }

    /** 배정 자격과 종류의 기존 참조를 유지한 채 논리 삭제를 해제한다. */
    public TaskResponse restore(long userId, long projectId, long taskId, TaskVersionRequest request) {
        LockedTask locked = lockTask(userId, projectId, taskId, null, TaskValues.version(request.expectedVersion()));
        Scope scope = locked.scope();
        ProjectTask task = locked.task();
        requireDeletionState(task, true);
        task.restore(actor(scope), now());
        record(scope, task, "RESTORED", null, null, null, List.of());
        notify(scope, task, assignedUser(scope, task.getAssigneeProjectMemberId()), "작업이 복원되었습니다.");
        return outcome(scope, task, false, false).task();
    }

    private LockedTask lockTask(long userId, long projectId, long taskId, Long requestedAssignee, long version) {
        Long previousAssignee = tasks.findAssignee(projectId, taskId).orElse(null);
        List<Long> toLock = List.of();
        if (previousAssignee != null) {
            toLock = requestedAssignee == null ? List.of(previousAssignee) : List.of(previousAssignee, requestedAssignee);
        }
        Scope scope = permissions.lockForWrite(projectId, userId, toLock);
        // 접근 검사 이전에는 작업의 존재 여부를 공개하지 않는다.
        if (previousAssignee == null) {
            throw new ApiException(ApiErrorCode.TASK_NOT_FOUND);
        }
        ProjectTask task = tasks.findForWrite(projectId, taskId)
                .orElseThrow(() -> new ApiException(ApiErrorCode.TASK_NOT_FOUND));
        if (task.getVersion() != version || !Objects.equals(task.getAssigneeProjectMemberId(), previousAssignee)) {
            throw new ApiException(ApiErrorCode.TASK_VERSION_CONFLICT);
        }
        if (queries.settled(Set.of(taskId)).contains(taskId)) {
            throw new ApiException(ApiErrorCode.TASK_ALREADY_SETTLED);
        }
        return new LockedTask(scope, task);
    }

    private static void requireDeletionState(ProjectTask task, boolean deleted) {
        if ((task.getDeletedAt() != null) != deleted) {
            throw new ApiException(ApiErrorCode.INVALID_RESOURCE_STATE);
        }
    }

    private static boolean transitionAllowed(String previous, String next) {
        return switch (previous) {
            case "WAITING" -> "PROGRESS".equals(next);
            case "PROGRESS" -> "REVIEW".equals(next);
            case "REVIEW" -> "PROGRESS".equals(next) || "COMPLETED".equals(next);
            case "COMPLETED" -> "REVIEW".equals(next);
            default -> false;
        };
    }

    private void requireActiveType(Scope scope, long typeId) {
        TaskType type = types.findForAssignment(scope.project().getWorkspaceId(), typeId)
                .orElseThrow(() -> new ApiException(ApiErrorCode.TASK_TYPE_NOT_FOUND));
        if (!type.isActive()) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
    }

    private static ProjectMember activeAssignee(Scope scope, long id) {
        ProjectMember member = scope.assignees().get(id);
        if (!"NONE".equals(TaskReadService.issue(member.isActive(), member.getPermissionLevel(),
                member.getWorkspaceMember().getStatus()))) {
            throw new ApiException(ApiErrorCode.TASK_ASSIGNEE_REASSIGNMENT_REQUIRED);
        }
        return member;
    }

    private static long assignedUser(Scope scope, long assigneeId) {
        return scope.assignees().get(assigneeId).getWorkspaceMember().getUserId();
    }

    private static List<TaskFieldChange> changes(ProjectTask task, TaskValues values) {
        List<TaskFieldChange> result = new ArrayList<>();
        addChange(result, "taskTypeId", task.getTaskTypeId(), values.taskTypeId());
        addChange(result, "content", task.getContent(), values.content());
        addChange(result, "assigneeProjectMemberId", task.getAssigneeProjectMemberId(), values.assigneeId());
        addChange(result, "startDate", task.getStartDate(), values.startDate());
        addChange(result, "endDate", task.getEndDate(), values.endDate());
        addChange(result, "workerAmount", task.getWorkerAmount().toPlainString(), values.workerAmount().toPlainString());
        return result;
    }

    private static void addChange(List<TaskFieldChange> target, String field, Object previous, Object next) {
        if (!Objects.equals(previous, next)) {
            target.add(new TaskFieldChange(field, Objects.toString(previous, null), Objects.toString(next, null)));
        }
    }

    private void record(Scope scope, ProjectTask task, String event, String previous, String next, String reason,
            List<TaskFieldChange> changes) {
        String fields = changes.isEmpty() ? null : json.writeValueAsString(changes);
        histories.save(new ProjectTaskHistory(task.getProjectTaskId(), event, previous, next, reason, fields,
                actor(scope), now()));
    }

    private void notify(Scope scope, ProjectTask task, long recipient, String message) {
        notifications.taskUpdate(recipient, scope.actor().getUserId(), scope.project().getWorkspaceId(),
                task.getProjectId(), task.getProjectTaskId(), scope.project().getTitle(),
                scope.actor().getUser().getName(), message);
    }

    private TaskMutationResponse outcome(Scope scope, ProjectTask task, boolean checkDueDate, boolean upload) {
        tasks.flush();
        LocalDate dueDate = scope.project().getDueDate();
        boolean warning = checkDueDate && dueDate != null && task.getEndDate() != null
                && task.getEndDate().isAfter(dueDate);
        return new TaskMutationResponse(reads.current(scope, task.getProjectTaskId()), warning,
                warning ? dueDate : null, upload);
    }

    private static long actor(Scope scope) {
        return scope.actor().getWorkspaceMemberId();
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }

    private record LockedTask(Scope scope, ProjectTask task) {
    }
}
