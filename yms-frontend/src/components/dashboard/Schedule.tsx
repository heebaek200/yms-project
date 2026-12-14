import { useEffect, useState, type ReactNode } from 'react';
import { useNavigate } from 'react-router';
import {
    getDashboardSchedule,
    type DashboardScheduleResponse,
    type ScheduleRoleFilter,
    type ScheduleStatusFilter,
    type TodayDeadline
} from '../../api/dashboard/schedule';
import SchedulerCalendar, { type SchedulerDateRange, type SchedulerEventClickData } from './SchedulerCalendar';
import { toFullCalendarEvents } from './schedulerCalendarAdapter';
import DeadlineFeed from './DeadlineFeed';
import { isRetryableReadError } from '../../api/errors';
import FeedbackMessage from '../common/FeedbackMessage';
import type { DashboardRequestContext } from '../../api/dashboard/types';

import './Schedule.css';

type DashboardScheduleProps = {
    workspaceId: number;
    context: DashboardRequestContext;
    onAccessDenied: () => void;
    status: ScheduleStatusFilter;
    role: ScheduleRoleFilter;
    mineOnly: boolean;
    channelId: number | null;
    keyword: string;
    children?: ReactNode;
};

/**
 * 현재 Workspace와 필터에 맞는 Schedule API를 한 번 호출합니다.
 * 동일한 응답을 Calendar와 오늘 마감 피드로 나누어 전달하고 로딩·오류 상태를 공유하며,
 * Calendar 범위 또는 필터가 바뀌면 최신 조건으로 데이터를 다시 조회합니다.
 */
function DashboardSchedule({
    workspaceId,
    context,
    onAccessDenied,
    status,
    role,
    mineOnly,
    channelId,
    keyword,
    children
}: DashboardScheduleProps) {

    const navigate = useNavigate();

    const [retry, setRetry] = useState(0);
    const [isLoading, setIsLoading] = useState(true);       // 초기 호출 동작 중 로딩
    const [mockData, setMockData] = useState<DashboardScheduleResponse | null>(null);

    const [dateRange, setDateRange] =
        useState<SchedulerDateRange | null>(
            null
        );

    /**
     * 캘린더에서 선택된 일정의 작업 탭으로 이동하고 해당 작업을 anchor로 전달합니다.
     */
    const handleEventClick = (
        event: SchedulerEventClickData
    ) => {
        navigate(`/projects/${event.projectId}/tasks?taskId=${event.taskId}`);
    };

    /**
     * 오늘 마감 항목도 Calendar와 동일하게 선택 작업이 보이는 목록 위치로 이동합니다.
     */
    const handleDeadlineClick = (
        deadline: TodayDeadline
    ) => {
        navigate(`/projects/${deadline.projectId}/tasks?taskId=${deadline.taskId}`);
    };

    /**
     * Workspace, 날짜 범위 또는 필터가 바뀔 때마다 새 조건으로 조회합니다.
     * Workspace ID는 실제 API URL의 업무 데이터 경계를 결정합니다.
     */
    useEffect(() => {
        if (!dateRange) {
            return;
        }

        let isCurrentRequest = true;

        /**
         * 현재 FullCalendar가 표시하고 있는 날짜 범위의 일정을 조회합니다.
         * 요청 도중 다른 날짜 범위로 이동한 경우 이전 응답은 반영하지 않습니다.
         * 실제 API 적용 시에는 AbortController 등을 이용한 요청 취소로 교체할 수 있습니다.
         */
        const loadDashboardSchedule = async () => {
            try {
                setIsLoading(true);
                // 재조회 중 이전 성공 또는 오류 응답이 현재 조건의 결과처럼 남지 않도록 비웁니다.
                setMockData(null);

                const data =
                    await getDashboardSchedule(
                        workspaceId,
                        {
                            startDate: dateRange.startDate,
                            endDate: dateRange.endDate,
                            status,
                            role,
                            mineOnly,
                            channelId: channelId ?? undefined,
                            keyword
                        },
                        context
                    );

                // Workspace나 필터가 다시 바뀌었다면 이전 요청의 응답은 무시합니다.
                if (!isCurrentRequest) {
                    return;
                }

                if (!data.success && data.errorCode === 'FORBIDDEN_WORKSPACE_ACCESS') {
                    onAccessDenied();
                    return;
                }

                setMockData(data);

            } catch (error) {
                if (!isCurrentRequest) {
                    return;
                }

                console.error(error);

                setMockData({
                    success: false,
                    errorCode: 'NETWORK_ERROR',
                    message: '일정을 불러오지 못했습니다.',
                    errors: null
                });

            } finally {
                if (isCurrentRequest) {
                    setIsLoading(false);
                }
            }
        };

        loadDashboardSchedule();

        return () => {
            isCurrentRequest = false;
        };
        
    }, [
        retry,
        dateRange,
        workspaceId,
        status,
        role,
        mineOnly,
        channelId,
        keyword,
        onAccessDenied,
        context
    ]);

    const handleRangeChange = (
        range: SchedulerDateRange
    ) => {
        // FullCalendar가 동일 범위를 다시 전달할 때 불필요한 재조회를 막습니다.
        if (
            dateRange?.startDate === range.startDate
            && dateRange?.endDate === range.endDate
        ) {
            return;
        }

        // View 전환 직후 빈 결과가 먼저 보이지 않도록 범위 변경 시점에 즉시 로딩으로 전환합니다.
        setIsLoading(true);
        setMockData(null);
        setDateRange(range);
    };

    const calendarEvents = mockData?.success
        ? toFullCalendarEvents(
            mockData.data.calendarEvents
        )
        : [];

    const todayDeadlines = mockData?.success
        ? mockData.data.todayDeadlines
        : [];

    const failure = mockData && !mockData.success ? mockData : null;
    const canRetry = failure && isRetryableReadError(failure.errorCode);

    return (
        <div className="dashboard-schedule-layout">
            <div className="dashboard-schedule-calendar">
                {/* 오류가 나도 캘린더를 유지해 재시도 시 같은 기간과 보기로 조회합니다. */}
                {failure && (
                    <FeedbackMessage
                        type="error"
                        message={failure.message}
                        onRetry={canRetry ? () => setRetry(value => value + 1) : undefined}
                    />
                )}
                <SchedulerCalendar
                    events={calendarEvents}
                    isLoading={isLoading}
                    onRangeChange={handleRangeChange}
                    onEventClick={handleEventClick}
                />
            </div>

            <aside className="dashboard-schedule-sidebar">
                {/* 같은 Schedule 응답의 마감 목록을 우측 피드로 전달해 중복 호출을 방지합니다. */}
                {!failure && (
                    <DeadlineFeed
                        deadlines={todayDeadlines}
                        isLoading={isLoading}
                        onDeadlineClick={handleDeadlineClick}
                    />
                )}

                {/* 알림은 자체 상태를 유지하면서 Dashboard가 같은 보조 열에 조합합니다. */}
                {children}
            </aside>
        </div>
    );
}

export default DashboardSchedule;
