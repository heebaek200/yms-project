package com.yms.dashboard.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import com.yms._core.security.ResourceAccessGuard;
import com.yms.dashboard.dto.ScheduleCriteria;
import com.yms.dashboard.dto.ScheduleResponse;
import com.yms.dashboard.dto.ScheduleResponse.CalendarEvent;
import com.yms.dashboard.dto.ScheduleResponse.TodayDeadline;
import com.yms.dashboard.repository.ScheduleQueries;
import com.yms.dashboard.repository.ScheduleQueries.Row;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 동일한 지급액 권한과 일정 필터로 달력 및 오늘 마감 정보를 만든다. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class ScheduleReadService {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final ResourceAccessGuard access;
    private final ScheduleQueries schedules;
    private final Clock clock;

    /** 활성 제작팀 권한, 일정 조회, 서울 기준 날짜를 연결한다. */
    public ScheduleReadService(ResourceAccessGuard access, ScheduleQueries schedules, Clock clock) {
        this.access = access;
        this.schedules = schedules;
        this.clock = clock;
    }

    /** 달력의 한쪽 날짜를 채우되 오늘 마감 여부는 원본 종료일로만 판단한다. */
    public ScheduleResponse read(long workspaceId, long userId, ScheduleCriteria criteria) {
        String role = access.requireWorkspaceMembership(userId, workspaceId);
        boolean manager = "OWNER".equals(role) || "ADMIN".equals(role);
        LocalDate today = LocalDate.now(clock.withZone(SEOUL));
        List<CalendarEvent> events = new ArrayList<>();
        List<TodayDeadline> deadlines = new ArrayList<>();
        for (Row row : schedules.find(workspaceId, userId, manager, criteria)) {
            events.add(event(row));
            if (today.equals(row.endDate()) && !"COMPLETED".equals(row.status())) {
                deadlines.add(new TodayDeadline(row.taskId(), row.projectId(), row.projectTitle(), row.taskTypeId(),
                        row.taskTypeName(), row.workerName(), row.endDate(), row.status()));
            }
        }
        return new ScheduleResponse(events, deadlines);
    }

    private static CalendarEvent event(Row row) {
        LocalDate start = row.startDate() == null ? row.endDate() : row.startDate();
        LocalDate end = row.endDate() == null ? row.startDate() : row.endDate();
        BigDecimal amount = row.workerAmount();
        return new CalendarEvent(row.taskId(), row.projectId(), row.projectTitle(), row.taskTypeId(),
                row.taskTypeName(), row.workerName(), start, end, row.status(),
                amount == null ? null : amount.setScale(2).toPlainString());
    }
}
