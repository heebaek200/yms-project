package com.yms.workspace.repository;

import com.yms.workspace.entity.WorkspaceInvitationRateLock;
import com.yms.workspace.entity.WorkspaceInvitationRateLockId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 발신 계정과 수신 이메일별 초대 한도 잠금 키의 기본 저장과 조회를 제공합니다. */
public interface WorkspaceInvitationRateLockRepository extends JpaRepository<WorkspaceInvitationRateLock, WorkspaceInvitationRateLockId> {

    /** 없으면 키를 만들고 이미 있으면 같은 행의 배타 잠금을 얻습니다. */
    @Modifying
    // MySQL의 단일 upsert로 첫 요청의 INSERT와 기존 키의 행 잠금을 원자적으로 처리한다.
    @Query(value = """
            INSERT INTO workspace_invitation_rate_locks (scope, key_hash)
            VALUES (:scope, :keyHash)
            ON DUPLICATE KEY UPDATE key_hash = key_hash
            """, nativeQuery = true)
    void lockOrCreate(@Param("scope") String scope, @Param("keyHash") byte[] keyHash);
}
