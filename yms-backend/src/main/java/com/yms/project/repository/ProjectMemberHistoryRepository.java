package com.yms.project.repository;

import com.yms.project.entity.ProjectMemberHistory;
import org.springframework.data.jpa.repository.JpaRepository;

/** 프로젝트 참여와 권한 변경 이력의 기본 저장과 조회를 제공합니다. */
public interface ProjectMemberHistoryRepository extends JpaRepository<ProjectMemberHistory, Long> {
}
