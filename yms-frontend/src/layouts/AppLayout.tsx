import { useLayoutEffect, useRef, useState, type ReactNode } from 'react';
import { Outlet, useLocation, useNavigate, useNavigationType } from 'react-router';
import AppHeader from '../components/common/AppHeader';
import NotificationProvider from '../contexts/NotificationContext';
import { useWorkspace } from '../hooks/useWorkspace';
import {
    getNotificationHistoryDestination,
    isNotificationPushPending,
    readNotificationHistoryWorkspaceId,
    rememberNotificationHistoryWorkspace,
    replaceNotificationHistoryState,
    replaceNotificationHistoryWorkspace
} from '../navigation/notificationNavigationHistory';

import { projectAccessEvent } from '../api/rest/request';
import './AppLayout.css';

/**
 * 인증 후 공통 Header와 하위 페이지가 표시되는 기본 레이아웃입니다.
 * NotificationProvider를 이 범위에 배치해 인증 화면끼리 알림 상태를 공유합니다.
 * 로그인·초기 설정 화면에서는 불필요한 알림 조회가 발생하지 않습니다.
 */
function AppLayout() {
    const { currentWorkspace } = useWorkspace();
    const { pathname } = useLocation();
    const navigate = useNavigate();
    const [accessRevision, setAccessRevision] = useState(0);

    // 접근이 회수된 프로젝트의 기존 작업 금액과 열린 편집창을 즉시 폐기한다.
    useLayoutEffect(() => {
        const projectId = Number(/^\/projects\/(\d+)(?:\/|$)/.exec(pathname)?.[1]);
        if (!projectId) return;
        const revoke = (event: Event) => {
            const { id, denied } = (event as CustomEvent<{ id: number; denied: boolean }>).detail;
            if (id !== projectId) return;
            setAccessRevision(value => value + 1);
            if (denied) void navigate('/projects', { replace: true });
        };
        window.addEventListener(projectAccessEvent, revoke);
        return () => window.removeEventListener(projectAccessEvent, revoke);
    }, [pathname, navigate]);
    return (
        <NotificationProvider>
            <div className="app-layout">
                <AppHeader />

                <main className="app-main">
                    <NotificationHistoryBoundary>
                        <Outlet key={currentWorkspace?.workspaceId + '-' + currentWorkspace?.myRole + '-' + accessRevision} />
                    </NotificationHistoryBoundary>
                </main>
            </div>
        </NotificationProvider>
    );
}

/**
 * 알림으로 교차 Workspace 이동한 이력을 복원할 때 현재 Workspace 선택은 유지합니다.
 * 이전 Workspace의 상세 ID와 전용 필터를 적용하기 전에 현재 화면의 전환 정책으로 URL을 정리합니다.
 */
function NotificationHistoryBoundary({ children }: { children: ReactNode }) {
    const location = useLocation();
    const navigate = useNavigate();
    const navigationType = useNavigationType();
    const { currentWorkspace } = useWorkspace();
    const previousLocationKey = useRef<string | null>(null);
    const restoredHistoryEntry = previousLocationKey.current !== location.key;
    const historyWorkspaceId = readNotificationHistoryWorkspaceId(location.state);
    const shouldNormalize = navigationType === 'POP'
        && restoredHistoryEntry
        && !isNotificationPushPending()
        && currentWorkspace !== null
        && historyWorkspaceId !== null
        && historyWorkspaceId !== currentWorkspace.workspaceId;
    const destination = getNotificationHistoryDestination(
        location.pathname,
        location.search
    );
    const keepsCurrentUrl = destination.pathname === location.pathname
        && destination.search === new URLSearchParams(location.search).toString();
    const shouldSuspend = shouldNormalize && !keepsCurrentUrl;

    useLayoutEffect(() => {
        previousLocationKey.current = location.key;
        if (currentWorkspace) rememberNotificationHistoryWorkspace(currentWorkspace.workspaceId);
    }, [currentWorkspace, location.key]);

    useLayoutEffect(() => {
        if (!shouldNormalize || !currentWorkspace) return;

        // URL 정리가 필요 없는 POP은 Router key와 scroll을 바꾸지 않아 열린 폼 상태를 보존합니다.
        if (keepsCurrentUrl) {
            replaceNotificationHistoryWorkspace(currentWorkspace.workspaceId);
            return;
        }

        navigate({ pathname: destination.pathname, search: destination.search }, {
            replace: true,
            state: replaceNotificationHistoryState(
                location.state,
                currentWorkspace.workspaceId
            )
        });
    }, [
        currentWorkspace,
        destination.pathname,
        destination.search,
        keepsCurrentUrl,
        location.pathname,
        location.search,
        location.state,
        navigate,
        navigationType,
        restoredHistoryEntry,
        shouldNormalize
    ]);

    // 이전 Workspace의 ID·필터를 제거해야 할 때만 하위 화면 조회를 URL 정리 완료까지 보류합니다.
    return shouldSuspend ? null : children;
}

export default AppLayout;
