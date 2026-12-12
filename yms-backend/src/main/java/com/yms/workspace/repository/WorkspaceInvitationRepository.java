package com.yms.workspace.repository;

import com.yms.workspace.entity.WorkspaceInvitation;
import org.springframework.data.jpa.repository.JpaRepository;

/** 제작팀의 이메일 초대의 기본 저장과 조회를 제공합니다. */
public interface WorkspaceInvitationRepository extends JpaRepository<WorkspaceInvitation, Long> {
}
