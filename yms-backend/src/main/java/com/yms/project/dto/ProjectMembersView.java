package com.yms.project.dto;

import java.util.List;

/** 참여자 목록 화면이 사용하는 프로젝트 설정, 관리 가능 여부와 참여자 배열입니다. */
public record ProjectMembersView(long projectId, String projectTitle, String channelName, String ownerName,
                                 String status, long version, boolean archived, boolean canManage,
                                 List<ProjectMemberItem> activeMembers, List<ProjectMemberItem> inactiveMembers) {
}
