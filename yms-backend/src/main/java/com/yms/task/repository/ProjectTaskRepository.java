package com.yms.task.repository;

import java.util.Optional;

import com.yms.task.entity.ProjectTask;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 프로젝트에서 수행할 세부 작업의 기본 저장과 조회를 제공합니다. */
public interface ProjectTaskRepository extends JpaRepository<ProjectTask, Long> {
    /** 다른 잠금을 계획할 때 필요한 담당자 ID만 조회한다. */
    @Query("""
            SELECT task.assigneeProjectMemberId FROM ProjectTask task
            WHERE task.projectId = :projectId AND task.projectTaskId = :taskId
            """)
    Optional<Long> findAssignee(@Param("projectId") long projectId, @Param("taskId") long taskId);

    /** 프로젝트 잠금을 획득한 뒤 현재 작업의 행을 쓰기 잠금으로 조회한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT task FROM ProjectTask task
            WHERE task.projectId = :projectId AND task.projectTaskId = :taskId
            """)
    Optional<ProjectTask> findForWrite(@Param("projectId") long projectId, @Param("taskId") long taskId);

    /** 완료되지 않았고 삭제되지 않은 작업이 남아 있는지 확인한다. */
    boolean existsByProjectIdAndProjectTaskIdNotAndDeletedAtIsNullAndStatusNot(long projectId, long taskId,
            String status);
}
