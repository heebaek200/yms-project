package com.yms.task.repository;

import java.util.List;
import java.util.Optional;

import com.yms.task.dto.TaskTypeResponse;
import com.yms.task.entity.TaskType;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 제작팀별 작업 종류의 기본 저장과 조회를 제공합니다. */
public interface TaskTypeRepository extends JpaRepository<TaskType, Long> {
    /** 제작팀의 작업 종류를 ID 순으로 조회하며 선택 시 비활성 항목을 제외한다. */
    @Query("""
            SELECT NEW com.yms.task.dto.TaskTypeResponse(taskType.taskTypeId, taskType.name, taskType.isActive)
            FROM TaskType taskType
            WHERE taskType.workspaceId = :workspaceId AND (:activeOnly = FALSE OR taskType.isActive = TRUE)
            ORDER BY taskType.taskTypeId
            """)
    List<TaskTypeResponse> list(@Param("workspaceId") long workspaceId, @Param("activeOnly") boolean activeOnly);

    /** 제작팀 경계 안에서 작업 종류의 변경 또는 삭제를 독점한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT taskType FROM TaskType taskType
            WHERE taskType.workspaceId = :workspaceId AND taskType.taskTypeId = :taskTypeId
            """)
    Optional<TaskType> findForWrite(@Param("workspaceId") long workspaceId, @Param("taskTypeId") long taskTypeId);

    /** 작업을 배정하는 트랜잭션에서 작업 종류의 현재 활성 여부를 보호한다. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("""
            SELECT taskType FROM TaskType taskType
            WHERE taskType.workspaceId = :workspaceId AND taskType.taskTypeId = :taskTypeId
            """)
    Optional<TaskType> findForAssignment(@Param("workspaceId") long workspaceId, @Param("taskTypeId") long taskTypeId);

    /** DB 고유 제약과 같은 정규화된 키로 활성·비활성 종류를 모두 찾는다. */
    Optional<TaskType> findByWorkspaceIdAndNameKey(long workspaceId, String nameKey);

    /** 논리 삭제된 작업을 포함하여 이 종류를 사용하는 작업이 있는지 확인한다. */
    @Query("""
            SELECT CASE WHEN COUNT(task) > 0 THEN TRUE ELSE FALSE END
            FROM ProjectTask task WHERE task.taskTypeId = :taskTypeId
            """)
    boolean hasReferences(@Param("taskTypeId") long taskTypeId);
}
