package com.yms.project.dto;

import com.fasterxml.jackson.annotation.JsonUnwrapped;

/** 참여자 추가 후 갱신된 목록과 현재 담당 자격을 회복한 작업 수입니다. */
public record ProjectMemberAdded(@JsonUnwrapped ProjectMembersView members, long restoredIncompleteTaskCount) {
}
