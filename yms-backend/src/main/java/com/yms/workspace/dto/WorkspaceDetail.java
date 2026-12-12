package com.yms.workspace.dto;

/** 현재 사용자의 활성 멤버십을 포함한 제작팀 설정 정보입니다. */
public record WorkspaceDetail(long workspaceId, String name, String myRole, long activeProjectCount,
                              String description, long myWorkspaceMemberId) {
}
