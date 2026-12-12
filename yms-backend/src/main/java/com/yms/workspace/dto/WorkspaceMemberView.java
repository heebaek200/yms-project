package com.yms.workspace.dto;

import java.time.Instant;
import java.util.List;

import com.yms.user.entity.UserRoleName;

/** 멤버 관리 화면에서 사용하는 조직 멤버십과 현재 활동 정보입니다. */
public record WorkspaceMemberView(long workspaceMemberId, long userId, String name, String email,
                                  List<UserRoleName> professionalRoles, String workspaceRole, String status,
                                  Instant joinedAt, Instant leftAt, long ownedProjectCount) {
}
