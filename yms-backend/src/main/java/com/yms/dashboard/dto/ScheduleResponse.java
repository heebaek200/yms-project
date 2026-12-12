package com.yms.dashboard.dto;

import java.time.LocalDate;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/** 같은 권한과 조건으로 조회한 달력 일정 및 오늘 마감 작업 목록이다. */
public record ScheduleResponse(List<CalendarEvent> calendarEvents, List<TodayDeadline> todayDeadlines) {
    /** 달력 범위가 채워진 일정이며 지급액은 조회 권한이 있을 때만 포함한다. */
    public record CalendarEvent(long taskId, long projectId, String projectTitle, long taskTypeId, String taskTypeName,
                                String workerName, LocalDate startDate, LocalDate endDate, String taskStatus,
                                @JsonInclude(JsonInclude.Include.NON_NULL) String workerAmount) {
    }

    /** 서울 기준 오늘이 원본 종료일인 미완료 작업의 마감 항목이다. */
    public record TodayDeadline(long taskId, long projectId, String projectTitle, long taskTypeId, String taskTypeName,
                                String workerName, LocalDate endDate, String taskStatus) {
    }
}
