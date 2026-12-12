package com.yms.workspace.repository;

import com.yms.workspace.entity.WorkspaceInvitationRateLock;
import com.yms.workspace.entity.WorkspaceInvitationRateLockId;
import org.springframework.data.jpa.repository.JpaRepository;

/** 발신 계정과 수신 이메일별 초대 한도 잠금 키의 기본 저장과 조회를 제공합니다. */
public interface WorkspaceInvitationRateLockRepository extends JpaRepository<WorkspaceInvitationRateLock, WorkspaceInvitationRateLockId> {
}
