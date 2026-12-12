package com.yms.workspace.repository;

import com.yms.workspace.entity.Workspace;
import org.springframework.data.jpa.repository.JpaRepository;

/** 업무를 수행하는 제작팀의 기본 저장과 조회를 제공합니다. */
public interface WorkspaceRepository extends JpaRepository<Workspace, Long> {
}
