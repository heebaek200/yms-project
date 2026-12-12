package com.yms.dashboard.dto;

import java.math.BigDecimal;
import java.util.List;

/** 제작팀 관리자가 보는 프로젝트 상태, 진척률과 작업자별 업무량입니다. */
public record DashboardMetricsOperations(List<StatusCount> statusDistribution, List<ProjectProgress> projectProgress,
                                         List<WorkerLoad> workerLoad) {

    /** 프로젝트 상태별 건수입니다. */
    public record StatusCount(String status, long count) {
    }

    /** 현재 프로젝트의 작업 완료 현황과 총 작업이 있을 때의 완료 백분율입니다. */
    public record ProjectProgress(long projectId, String title, String status, long completedTaskCount,
                                  long totalTaskCount, BigDecimal progressPercent) {
    }

    /** 기존 담당 정보를 기준으로 집계한 작업자별 미완료 배정입니다. */
    public record WorkerLoad(long workspaceMemberId, String name, long assignedTaskCount, long inProgressTaskCount) {
    }
}
