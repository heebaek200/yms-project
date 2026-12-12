package com.yms.projectgroup.repository;

import com.yms.projectgroup.entity.ProjectGroup;
import org.springframework.data.jpa.repository.JpaRepository;

/** 프로젝트를 묶는 프로젝트 그룹의 기본 저장과 조회를 제공합니다. */
public interface ProjectGroupRepository extends JpaRepository<ProjectGroup, Long> {
}
