package com.yms.project.dto;

import java.util.List;

import com.yms.user.entity.UserRoleName;

/** 프로젝트 최초 참여 또는 재참여가 가능한 활성 제작팀 멤버입니다. */
public record ProjectMemberCandidate(long workspaceMemberId, Long projectMemberId, String name, String email,
                                     List<UserRoleName> professionalRoles, boolean rejoining,
                                     long incompleteTaskCount) {
}
