package com.yms.task.service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.error.PersistenceConstraints;
import com.yms._core.security.ResourceAccessGuard;
import com.yms._core.validation.ApiInput;
import com.yms.task.dto.TaskTypeDeletionResponse;
import com.yms.task.dto.TaskTypeRequest;
import com.yms.task.dto.TaskTypeResponse;
import com.yms.task.entity.TaskType;
import com.yms.task.repository.TaskTypeRepository;
import com.yms.workspace.service.WorkspaceMemberAccess;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** 제작팀의 작업 종류를 등록하고 기존 업무에서 사용하는 항목을 보호한다. */
@Service
public class TaskTypeService {
    private static final List<String> DEFAULT_NAMES = List.of("가편집", "종합 편집", "자막", "썸네일");
    private static final String NAME_UNIQUE = "uq_task_types_workspace_id_name_key";

    private final TaskTypeRepository types;
    private final WorkspaceMemberAccess members;
    private final ResourceAccessGuard access;
    private final Clock clock;
    private final TransactionTemplate writes;

    /** 작업 종류 저장소, 권한 검사 및 동시 등록의 트랜잭션 경계를 설정한다. */
    public TaskTypeService(TaskTypeRepository types, WorkspaceMemberAccess members, ResourceAccessGuard access,
            Clock clock, PlatformTransactionManager transactions) {
        this.types = types;
        this.members = members;
        this.access = access;
        this.clock = clock;
        writes = new TransactionTemplate(transactions);
        writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** 새 제작팀을 만드는 트랜잭션 안에서 기본 작업 종류 네 개를 등록한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void provisionDefaults(long workspaceId, long actorUserId) {
        Instant created = now();
        for (String name : DEFAULT_NAMES) {
            types.save(TaskType.register(workspaceId, name, actorUserId, created));
        }
    }

    /** 활성 멤버에게만 제작팀의 작업 종류를 ID 순으로 보여 준다. */
    @Transactional(readOnly = true)
    public List<TaskTypeResponse> list(long userId, long workspaceId, String activeOnly) {
        access.requireWorkspaceMembership(userId, workspaceId);
        return types.list(workspaceId, ApiInput.activeOnly(activeOnly));
    }

    /** 같은 이름의 비활성 항목이 있으면 신규 등록 대신 재활성화를 안내한다. */
    public TaskTypeResponse create(long userId, long workspaceId, TaskTypeRequest input) {
        try {
            return Objects.requireNonNull(writes.execute(status -> {
                members.requireAdminForWrite(userId, workspaceId);
                String name = ApiInput.requiredText(input.name(), 100);
                types.findByWorkspaceIdAndNameKey(workspaceId, nameKey(name))
                        .ifPresent(existing -> rejectDuplicateForCreate(existing));
                return response(types.saveAndFlush(TaskType.register(workspaceId, name, userId, now())));
            }));
        } catch (DataIntegrityViolationException exception) {
            if (!PersistenceConstraints.matches(exception, NAME_UNIQUE)) {
                throw exception;
            }
            // 먼저 커밋한 요청의 행은 실패한 쓰기의 롤백 뒤에 조회한다.
            types.findByWorkspaceIdAndNameKey(workspaceId, nameKey(ApiInput.requiredText(input.name(), 100)))
                    .ifPresent(existing -> rejectDuplicateForCreate(existing));
            throw new ApiException(ApiErrorCode.TASK_TYPE_NAME_DUPLICATED);
        }
    }

    /** 생략된 이름이나 활성 상태를 유지하며 다른 항목과 이름이 겹치면 거절한다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TaskTypeResponse update(long userId, long workspaceId, long taskTypeId, TaskTypeRequest input) {
        members.requireAdminForWrite(userId, workspaceId);
        TaskType type = findForWrite(workspaceId, taskTypeId);
        if (!input.hasChanges()) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }

        String name = input.name() == null ? type.getName() : ApiInput.requiredText(input.name(), 100);
        boolean active = input.active() == null ? type.isActive() : ApiInput.requiredBoolean(input.active());
        if (types.findByWorkspaceIdAndNameKey(workspaceId, nameKey(name))
                .filter(existing -> existing.getTaskTypeId() != taskTypeId).isPresent()) {
            throw new ApiException(ApiErrorCode.TASK_TYPE_NAME_DUPLICATED);
        }

        type.changeDetails(name, active, userId, now());
        try {
            types.flush();
        } catch (DataIntegrityViolationException exception) {
            if (PersistenceConstraints.matches(exception, NAME_UNIQUE)) {
                throw new ApiException(ApiErrorCode.TASK_TYPE_NAME_DUPLICATED);
            }
            throw exception;
        }
        return response(type);
    }

    /** 논리 삭제된 작업을 포함해 어떤 작업에도 쓰이지 않는 종류만 삭제한다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TaskTypeDeletionResponse delete(long userId, long workspaceId, long taskTypeId) {
        members.requireAdminForWrite(userId, workspaceId);
        TaskType type = findForWrite(workspaceId, taskTypeId);
        if (types.hasReferences(taskTypeId)) {
            throw new ApiException(ApiErrorCode.TASK_TYPE_IN_USE);
        }
        types.delete(type);
        try {
            types.flush();
        } catch (DataIntegrityViolationException exception) {
            if (PersistenceConstraints.matches(exception, "fk_project_tasks_task_type_id")) {
                throw new ApiException(ApiErrorCode.TASK_TYPE_IN_USE);
            }
            throw exception;
        }
        return new TaskTypeDeletionResponse(taskTypeId);
    }

    private TaskType findForWrite(long workspaceId, long taskTypeId) {
        return types.findForWrite(workspaceId, taskTypeId)
                .orElseThrow(() -> new ApiException(ApiErrorCode.TASK_TYPE_NOT_FOUND));
    }

    private static void rejectDuplicateForCreate(TaskType existing) {
        throw new ApiException(existing.isActive() ? ApiErrorCode.TASK_TYPE_NAME_DUPLICATED
                : ApiErrorCode.INACTIVE_TASK_TYPE_NAME_DUPLICATED);
    }

    private static String nameKey(String name) {
        // Flyway의 name_key와 같은 영문 A–Z 변환을 사용해 비영문 문자의 표기는 보존한다.
        char[] key = name.toCharArray();
        for (int index = 0; index < key.length; index++) {
            char letter = key[index];
            if (letter >= 'A' && letter <= 'Z') {
                key[index] = (char) (letter - 'A' + 'a');
            }
        }
        return String.valueOf(key);
    }

    private static TaskTypeResponse response(TaskType type) {
        return new TaskTypeResponse(type.getTaskTypeId(), type.getName(), type.isActive());
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }
}
