package com.yms.task.repository;

import com.yms.task.entity.TaskType;
import org.springframework.data.jpa.repository.JpaRepository;

/** 제작팀별 작업 종류의 기본 저장과 조회를 제공합니다. */
public interface TaskTypeRepository extends JpaRepository<TaskType, Long> {
}
