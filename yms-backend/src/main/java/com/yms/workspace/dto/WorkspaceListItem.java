package com.yms.workspace.dto;

/** 현재 사용자의 권한과 참여 중인 프로젝트 수를 포함한 제작팀입니다. */
public record WorkspaceListItem(long workspaceId, String name, String myRole, long activeProjectCount) {
}
