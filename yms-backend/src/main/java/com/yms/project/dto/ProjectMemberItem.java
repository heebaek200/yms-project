package com.yms.project.dto;

import java.time.Instant;
import java.util.List;

import com.yms.user.entity.UserRoleName;

/** 프로젝트 참여자의 현재 권한과 제작팀 상태, 미완료 작업 건수입니다. */
public record ProjectMemberItem(long projectMemberId, long workspaceMemberId, long userId, String name, String email,
                                List<UserRoleName> professionalRoles, String permission, boolean active,
                                boolean isOwner, String workspaceMemberStatus, Instant joinedAt, Instant leftAt,
                                long incompleteTaskCount) {
}
