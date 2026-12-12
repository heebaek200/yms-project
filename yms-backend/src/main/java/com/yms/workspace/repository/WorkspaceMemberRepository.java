package com.yms.workspace.repository;

import com.yms.workspace.entity.WorkspaceMember;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** 제작팀의 조직 멤버의 기본 저장과 조회를 제공합니다. */
public interface WorkspaceMemberRepository extends JpaRepository<WorkspaceMember, Long> {

    /**
     * 제작팀에 저장된 사용자의 멤버십을 조회합니다.
     *
     * @param workspaceId 제작팀 ID
     * @param userId 사용자 ID
     * @return 조회한 멤버십 또는 빈 값
     */
    Optional<WorkspaceMember> findByWorkspaceIdAndUserId(Long workspaceId, Long userId);
}
