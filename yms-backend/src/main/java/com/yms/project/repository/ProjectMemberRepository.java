package com.yms.project.repository;

import com.yms.project.entity.ProjectMember;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** 프로젝트의 참여자와 편집 권한의 기본 저장과 조회를 제공합니다. */
public interface ProjectMemberRepository extends JpaRepository<ProjectMember, Long> {

    /**
     * 프로젝트에 저장된 제작팀 멤버의 참여를 조회합니다.
     *
     * @param projectId 프로젝트 ID
     * @param workspaceMemberId 제작팀 멤버 ID
     * @return 조회한 참여 이력 또는 빈 값
     */
    Optional<ProjectMember> findByProjectIdAndWorkspaceMemberId(Long projectId, Long workspaceMemberId);
}
