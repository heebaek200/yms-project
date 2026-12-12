package com.yms.workspace.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** 활성 제작팀 멤버에게 부여할 조직 권한을 지정합니다. */
public record WorkspaceRoleRequest(@NotNull @Pattern(regexp = "OWNER|ADMIN|MEMBER") String workspaceRole) {
}
