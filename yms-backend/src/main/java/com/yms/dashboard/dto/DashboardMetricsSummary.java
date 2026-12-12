package com.yms.dashboard.dto;

/** 현재 사용자가 볼 수 있는 프로젝트와 작업의 대시보드 요약입니다. */
public record DashboardMetricsSummary(long progressProjectCount, long myDueTaskCount, long reviewTaskCount,
                                      long dueSoonTaskCount) {
}
