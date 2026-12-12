package com.yms.project.repository;

import com.yms.project.entity.ProjectStatusHistory;
import org.springframework.data.jpa.repository.JpaRepository;

/** 프로젝트의 상태 전이 이력의 기본 저장과 조회를 제공합니다. */
public interface ProjectStatusHistoryRepository extends JpaRepository<ProjectStatusHistory, Long> {
}
