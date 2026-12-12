package com.yms.dashboard.service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.security.ResourceAccessGuard;
import com.yms.dashboard.dto.DashboardMetricsOperations;
import com.yms.dashboard.dto.DashboardMetricsOperations.ProjectProgress;
import com.yms.dashboard.dto.DashboardMetricsOperations.StatusCount;
import com.yms.dashboard.dto.DashboardMetricsSummary;
import com.yms.dashboard.repository.DashboardMetricsQueries;
import com.yms.workspace.entity.WorkspaceMember;
import com.yms.workspace.repository.WorkspaceMemberRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 현재 제작팀의 권한과 한국 업무일을 기준으로 대시보드 지표를 집계합니다. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class DashboardMetricsService {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final List<String> PROJECT_STATUSES = List.of("PLANNING", "EDITING", "REVIEW", "UPLOADED",
            "CANCELLED");
    private final ResourceAccessGuard access;
    private final WorkspaceMemberRepository members;
    private final DashboardMetricsQueries metrics;
    private final Clock clock;

    /** 현재 제작팀 역할과 한국 날짜를 집계 조건에 적용합니다. */
    public DashboardMetricsService(ResourceAccessGuard access, WorkspaceMemberRepository members,
            DashboardMetricsQueries metrics, Clock clock) {
        this.access = access;
        this.members = members;
        this.metrics = metrics;
        this.clock = clock;
    }

    /** 관리자는 제작팀 전체, 일반 멤버는 참여 프로젝트에 한해 요약을 조회합니다. */
    public DashboardMetricsSummary summary(long userId, long workspaceId) {
        String role = access.requireWorkspaceMembership(userId, workspaceId);
        long memberId = members.findByWorkspaceIdAndUserId(workspaceId, userId).map(WorkspaceMember::getWorkspaceMemberId)
                .orElseThrow(() -> new ApiException(ApiErrorCode.FORBIDDEN_WORKSPACE_ACCESS));
        boolean manager = "OWNER".equals(role) || "ADMIN".equals(role);
        return metrics.summary(workspaceId, memberId, manager, LocalDate.now(clock.withZone(SEOUL)));
    }

    /** 제작팀 관리자에게 전체 프로젝트 현황과 작업자별 업무량을 제공합니다. */
    public DashboardMetricsOperations operations(long userId, long workspaceId) {
        access.requireWorkspaceAdmin(userId, workspaceId);
        List<ProjectProgress> projects = metrics.projectProgress(workspaceId);
        Map<String, Long> projectCounts = projects.stream()
                .collect(Collectors.groupingBy(ProjectProgress::status, Collectors.counting()));
        List<StatusCount> distribution = PROJECT_STATUSES.stream()
                .map(status -> new StatusCount(status, projectCounts.getOrDefault(status, 0L))).toList();
        return new DashboardMetricsOperations(distribution, projects, metrics.workerLoad(workspaceId));
    }
}
