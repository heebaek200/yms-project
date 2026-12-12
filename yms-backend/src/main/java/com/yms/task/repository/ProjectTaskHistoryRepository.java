package com.yms.task.repository;

import com.yms.task.entity.ProjectTaskHistory;
import org.springframework.data.jpa.repository.JpaRepository;

/** 세부 작업의 업무상 변경 이력의 기본 저장과 조회를 제공합니다. */
public interface ProjectTaskHistoryRepository extends JpaRepository<ProjectTaskHistory, Long> {
}
