import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Link, Navigate, useLocation, useNavigate, useNavigationType } from 'react-router';
import FeedbackMessage from '../components/common/FeedbackMessage';
import ResourceNavigationLink from '../components/common/ResourceNavigationLink';
import WorkspaceAccessState from '../components/routing/WorkspaceAccessState';
import DashboardSummary from '../components/dashboard/Summary';
import DashboardSchedule from '../components/dashboard/Schedule';
import DashboardNotifications from '../components/dashboard/Notifications';
import DashboardOperations from '../components/dashboard/Operations';
import type { ScheduleRoleFilter, ScheduleStatusFilter } from '../api/dashboard/schedule';
import SchedulerFilter from '../components/dashboard/SchedulerFilter';
import { getWorkspaceChannels } from '../api/workspaces/channels';
import { useWorkspace } from '../hooks/useWorkspace';
import { useAuth } from '../contexts/AuthContext';
import { WORKSPACE_ADMIN_ROLES } from '../routes/navigation';
import type { ChannelSummary } from '../types/workspace';

import './DashboardPage.css';

/** 운영 권한을 잃은 방문에서만 공통 안내를 표시하고 재진입 시 최신 역할로 조회합니다. */
function DashboardPage() {
    const { user } = useAuth();
    const { currentWorkspace } = useWorkspace();
    const location = useLocation();
    const navigationType = useNavigationType();
    const denied = location.state?.dashboardAccessDenied;

    if (denied) {
        if (navigationType === 'REPLACE'
            && denied.userId === user?.userId
            && denied.workspaceId === currentWorkspace?.workspaceId) {
            return <WorkspaceAccessState />;
        }

        // 제작팀 전환과 이전 이력 복원에는 다른 방문의 권한 안내를 다시 적용하지 않습니다.
        return <Navigate to={location} replace state={{ ...location.state, dashboardAccessDenied: null }} />;
    }

    // 권한이 바뀐 첫 렌더부터 이전 요약·일정 금액과 진행 중인 조회를 함께 폐기합니다.
    return <DashboardContent key={`${user?.userId}:${currentWorkspace?.workspaceId}:${currentWorkspace?.myRole}`} />;
}

/** 일정과 개인 업무를 공통으로 표시하고 제작팀 관리자에게 운영 현황을 제공합니다. */
function DashboardContent() {

    const { user } = useAuth();

    const {
        currentWorkspace,
        refreshWorkspaces,
        isLoading: isWorkspaceLoading,
        errorMessage: workspaceErrorMessage
    } = useWorkspace();

    const location = useLocation();
    const navigate = useNavigate();
    const revalidating = useRef(false);

    /** 동시에 거절된 대시보드 요청은 한 번만 재검증하고 사용자·제작팀별로 안내를 구분합니다. */
    const handleAccessDenied = useCallback(() => {
        if (revalidating.current || !currentWorkspace || !user) return;
        revalidating.current = true;

        // 목록 재조회 중 Route Guard가 화면을 제거하므로 현재 방문에만 권한 변경 안내를 남깁니다.
        void navigate(location, {
            replace: true,
            state: {
                ...location.state,
                dashboardAccessDenied: { userId: user.userId, workspaceId: currentWorkspace.workspaceId }
            }
        });
        // 참여가 종료되면 공통 처리에서 선택을 해제하고 다른 탭에도 무효화를 전파합니다.
        void refreshWorkspaces();
    }, [currentWorkspace, location, navigate, refreshWorkspaces, user]);

    const [status, setStatus] = useState<ScheduleStatusFilter>('ALL');

    const [role, setRole] = useState<ScheduleRoleFilter>('ALL');

    const [mineOnly, setMineOnly] = useState(false);

    const [channelId, setChannelId] = useState<number | null>(null);

    const [channels, setChannels] = useState<ChannelSummary[]>([]);

    const [channelRetry, setChannelRetry] = useState(0);
    const [channelErrorMessage, setChannelErrorMessage] = useState<string | null>(null);

    const [keyword, setKeyword] = useState('');

    const [debouncedKeyword, setDebouncedKeyword] = useState('');

    // 역할 변경 시 다시 조회합니다. 실제 조회 범위는 각 Mock API에서 최신 멤버십으로 결정합니다.
    const dashboardContext = useMemo(() => ({
        userId: user?.userId ?? 0,
        workspaceRole: currentWorkspace?.myRole ?? 'MEMBER' as const
    }), [currentWorkspace?.myRole, user?.userId]);

    /**
     * 프로젝트 / 작업 검색어 입력이 멈춘 뒤 300ms가 지나면 실제 조회 검색어를 갱신합니다.
     * 사용자가 연속으로 입력하는 동안에는 이전 타이머를 취소하여
     * 문자 하나를 입력할 때마다 Schedule API가 호출되는 것을 방지합니다.
     */
    useEffect(() => {

        const timerId = window.setTimeout(() => {
            setDebouncedKeyword(keyword);
        }, 300);

        // 검색어가 300ms 안에 다시 변경되면 이전 예약을 취소합니다.
        return () => {
            window.clearTimeout(timerId);
        };

    }, [keyword]);

    // 제작팀을 전환할 때만 필터를 비우고 채널 재시도 중에는 선택한 조건을 유지합니다.
    useEffect(() => {
        setStatus('ALL');
        setRole('ALL');
        setMineOnly(false);
        setChannelId(null);
        setChannels([]);
        setKeyword('');
        setDebouncedKeyword('');
    }, [currentWorkspace]);

    useEffect(() => {
        if (!currentWorkspace) return;

        let isCurrentRequest = true;

        const loadChannels = async () => {
            try {
                setChannelErrorMessage(null);

                const response = await getWorkspaceChannels(
                    currentWorkspace.workspaceId,
                    dashboardContext.userId
                );

                if (isCurrentRequest) {
                    if (!response.success) {
                        throw new Error(response.message);
                    }

                    setChannels(response.data);
                }
            } catch (error) {
                if (!isCurrentRequest) {
                    return;
                }

                console.error(error);
                setChannels([]);
                setChannelErrorMessage('채널 목록을 불러오지 못했습니다.');
            }
        };

        loadChannels();

        return () => {
            isCurrentRequest = false;
        };
    }, [currentWorkspace, dashboardContext.userId, channelRetry]);

    /** 캘린더의 조회 기간과 보기를 유지하고 일정 필터 카드의 조건만 초기화합니다. */
    const handleFilterReset = () => {
        setStatus('ALL');
        setRole('ALL');
        setMineOnly(false);
        setChannelId(null);
        setKeyword('');
        setDebouncedKeyword('');
    };

    if (isWorkspaceLoading) {
        return (
            <p className="dashboard-loading">
                제작팀을 불러오는 중...
            </p>
        );
    }

    if (workspaceErrorMessage || !currentWorkspace) {
        return (
            <p className="dashboard-loading">
                {workspaceErrorMessage ?? '사용 가능한 제작팀이 없습니다.'}
            </p>
        );
    }

    const canViewOperations = WORKSPACE_ADMIN_ROLES.includes(currentWorkspace.myRole);

    return (
        <div className="dashboard-page">

            {/* 페이지 상단 */}
            <header className="dashboard-header">
                <div>
                    <h1 className="dashboard-title">
                        대시보드
                    </h1>

                    <p className="dashboard-description">
                        <strong>{currentWorkspace.name}</strong>의 프로젝트 일정과 작업 현황을 한눈에 확인합니다.
                    </p>
                </div>

                <div className="dashboard-header-actions">
                    {canViewOperations && (
                        <ResourceNavigationLink to="/analytics" label="성과 분석" variant="detail" />
                    )}
                    <Link to="/projects?create=true" className="dashboard-create-button">새 프로젝트</Link>
                </div>
            </header>


            {/* 요약 정보 */}
            <section
                className="dashboard-summary"
                aria-labelledby="dashboard-summary-title"
            >
                <h2
                    id="dashboard-summary-title"
                    className="dashboard-section-title"
                >
                    작업 현황
                </h2>

                <div className="dashboard-summary__content">
                    {/* DashboardSummary 컴포넌트 */}
                    <DashboardSummary
                        workspaceId={currentWorkspace.workspaceId}
                        context={dashboardContext}
                        onAccessDenied={handleAccessDenied}
                    />
                </div>
            </section>


            {/* 필터 */}
            <section
                className="dashboard-filter"
                aria-labelledby="dashboard-filter-title"
            >
                <h2
                    id="dashboard-filter-title"
                    className="dashboard-section-title"
                >
                    일정 필터
                </h2>

                <div className="dashboard-filter__content">
                    <SchedulerFilter
                        status={status}
                        role={role}
                        mineOnly={mineOnly}
                        channelId={channelId}
                        channels={channels}
                        keyword={keyword}
                        onStatusChange={setStatus}
                        onRoleChange={setRole}
                        onMineOnlyChange={setMineOnly}
                        onChannelChange={setChannelId}
                        onKeywordChange={setKeyword}
                        onReset={handleFilterReset}
                    />

                    {channelErrorMessage && (
                        <FeedbackMessage
                            type="error"
                            message={channelErrorMessage}
                            onRetry={() => setChannelRetry(value => value + 1)}
                        />
                    )}
                </div>
            </section>


            {/* 스케줄러 */}
            <section
                className="dashboard-schedule"
                aria-labelledby="dashboard-schedule-title"
            >
                <div className="dashboard-section-header">
                    <h2
                        id="dashboard-schedule-title"
                        className="dashboard-section-title"
                    >
                        프로젝트 일정
                    </h2>
                </div>

                <div className="dashboard-schedule__content">
                    {/* DashboardSchedule 컴포넌트 */}
                    <DashboardSchedule
                        workspaceId={currentWorkspace.workspaceId}
                        context={dashboardContext}
                        onAccessDenied={handleAccessDenied}
                        status={status}
                        role={role}
                        mineOnly={mineOnly}
                        channelId={channelId}
                        keyword={debouncedKeyword}
                    >
                        <section
                            className="dashboard-notifications"
                            aria-labelledby="dashboard-notifications-title"
                        >
                            <div className="dashboard-section-header">
                                <h2
                                    id="dashboard-notifications-title"
                                    className="dashboard-section-title"
                                >
                                    최근 알림
                                </h2>
                            </div>

                            <div className="dashboard-notifications__content">
                                <DashboardNotifications
                                    workspaceId={currentWorkspace.workspaceId}
                                />
                            </div>
                        </section>
                    </DashboardSchedule>
                </div>
            </section>

            {canViewOperations && user && (
                <DashboardOperations
                    workspaceId={currentWorkspace.workspaceId}
                    userId={user.userId}
                    onAccessDenied={handleAccessDenied}
                />
            )}

        </div>
    );
}

export default DashboardPage;
