package com.yms.workspace.dto;

import java.util.List;

/** 제작팀 범위 및 모든 필터를 적용한 멤버 페이지입니다. */
public record WorkspaceMemberPage(List<WorkspaceMemberView> items, long totalCount, long page, int size) {
}
