package com.yms.project.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.yms.video.dto.VideoContentResponse;

/** 프로젝트 목록, 상세와 변경 결과를 공개 계약에 맞춰 반환합니다. */
public final class ProjectViews {
    private ProjectViews() {
    }

    /** 접근 권한과 진행 상황을 담은 프로젝트 목록 항목입니다. */
    public record ListItem(long projectId, long channelId, String title, String channelName, String ownerName,
                           String content, String projectGroupName, Long projectGroupId, String videoType, String status,
                           LocalDate dueDate, LocalDate plannedUploadDate, Instant archivedAt, Instant updatedAt,
                           long version, long taskCount, long completedTaskCount, boolean isParticipant,
                           String myAccessRole) {
    }

    /** 현재 프로젝트 정보와, 관리 권한이 있을 때만 제공하는 재무 금액입니다. */
    public record Info(long projectId, long workspaceId, long version, String title, String content, long channelId,
                       String channelName, Long projectGroupId, String projectGroupName, long ownerWorkspaceMemberId,
                       String ownerName, String defaultVideoType, String projectStatus, LocalDate dueDate,
                       LocalDate plannedUploadDate, boolean archived, Instant archivedAt, Instant updatedAt,
                       long taskCount, long completedTaskCount,
                       @JsonInclude(JsonInclude.Include.NON_NULL) String workerAmount,
                       @JsonInclude(JsonInclude.Include.NON_NULL) String directExpenseAmount,
                       @JsonInclude(JsonInclude.Include.NON_NULL) String directRevenueAmount) {
    }

    /** 최초 생성과 제작 상태 변경의 기록입니다. */
    public record StatusEntry(String previousStatus, String status, String changedByName, Instant changedAt) {
    }

    /** 접근 범위에 맞춘 프로젝트 정보, 활성 참여자, 이력 및 결과물입니다. */
    public record Detail(String myPermission, String workspaceRole, Info projectInfo, List<ProjectMemberItem> projectMembers,
                         List<StatusEntry> statusHistory, List<VideoContentResponse> videoContents) {
    }

    /** 프로젝트 목록에서 선택할 수 있는 한 그룹입니다. */
    public record GroupOption(long projectGroupId, String name) {
    }

    /** 프로젝트 목록에서 사용할 그룹 선택지입니다. */
    public record FilterOptions(List<GroupOption> projectGroups) {
    }

    /** 논리 삭제 요청에서 처리한 프로젝트입니다. */
    public record Deleted(long projectId) {
    }
}
