package com.yms.workspace.repository;

import com.yms.workspace.entity.WorkspaceInvitation;
import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** 제작팀의 이메일 초대의 기본 저장과 조회를 제공합니다. */
public interface WorkspaceInvitationRepository extends JpaRepository<WorkspaceInvitation, Long> {

    /** 가입 메일의 복귀 대상은 수신 주소가 일치하는 유효한 대기 초대로 제한합니다. */
    @Query("""
            SELECT COUNT(i) > 0
              FROM WorkspaceInvitation i
             WHERE i.workspaceInvitationId = :invitationId
               AND i.email = :email
               AND i.status = 'PENDING'
               AND (i.expiresAt IS NULL OR i.expiresAt > :now)
               AND i.workspace.isDeleted = FALSE
            """)
    boolean isPendingForEmail(long invitationId, String email, Instant now);
}
