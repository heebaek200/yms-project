package com.yms.project.repository;

import com.yms.project.entity.ProjectOwnerHistory;
import org.springframework.data.jpa.repository.JpaRepository;

/** 프로젝트 소유권 이전 이력의 기본 저장과 조회를 제공합니다. */
public interface ProjectOwnerHistoryRepository extends JpaRepository<ProjectOwnerHistory, Long> {
}
