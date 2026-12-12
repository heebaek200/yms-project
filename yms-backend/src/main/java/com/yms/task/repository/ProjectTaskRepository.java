package com.yms.task.repository;

import com.yms.task.entity.ProjectTask;
import org.springframework.data.jpa.repository.JpaRepository;

/** 프로젝트에서 수행할 세부 작업의 기본 저장과 조회를 제공합니다. */
public interface ProjectTaskRepository extends JpaRepository<ProjectTask, Long> {
}
