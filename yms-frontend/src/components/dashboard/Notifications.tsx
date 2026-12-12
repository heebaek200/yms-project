import { useLayoutEffect, useMemo, useRef, useState } from 'react';

import type { NotificationItem } from '../../api/notifications/notifications';
import { useNotifications } from '../../hooks/useNotifications';
import { useNotificationNavigation } from '../../hooks/useNotificationNavigation';
import { findNotificationForRetry } from '../../navigation/selectNotification';
import NotificationList from '../common/NotificationList';

import './Notifications.css';

type DashboardNotificationsProps = {
    workspaceId: number;
};

const DASHBOARD_NOTIFICATION_LIMIT = 5;

/**
 * 현재 Workspace의 최근 미확인 알림을 대시보드 피드로 표시합니다.
 * 공통 Provider 목록에서 필요한 항목만 파생하여 헤더와 읽음 상태를 공유합니다.
 * 공통 Drawer와 같은 대상 확인·읽음·이동 규칙을 사용합니다.
 */
function DashboardNotifications({ workspaceId }: DashboardNotificationsProps) {
    const notificationNavigation = useNotificationNavigation();
    const [lastSelectedNotificationId, setLastSelectedNotificationId] =
        useState<number | null>(null);
    const feedRef = useRef<HTMLDivElement>(null);

    const {
        notifications,
        isLoading,
        updatingNotificationIds,
        isReadingAll,
        loadErrorMessage,
        readAllError,
        readAllNotifications,
        refreshNotifications
    } = useNotifications();

    const workspaceUnreadNotifications = useMemo(
        () => notifications
            .filter(notification =>
                notification.workspaceId === workspaceId
                && !notification.read
            ),
        [notifications, workspaceId]
    );

    // 대시보드는 최근 항목만 보여주되 요약 개수는 Workspace의 전체 미확인 수를 유지합니다.
    const visibleNotifications = useMemo(
        () => workspaceUnreadNotifications.slice(0, DASHBOARD_NOTIFICATION_LIMIT),
        [workspaceUnreadNotifications]
    );

    /** 대시보드에서 선택한 알림의 행이 비활성화되거나 사라지면 포커스를 복구합니다. */
    useLayoutEffect(() => {
        if (!notificationNavigation.ownsSelection || lastSelectedNotificationId === null) return;

        const isSelectedNotificationVisible = visibleNotifications.some(
            notification => notification.notificationId === lastSelectedNotificationId
        );
        const isSelectedNotificationPending =
            notificationNavigation.pendingNotificationId === lastSelectedNotificationId;
        if (isSelectedNotificationVisible && !isSelectedNotificationPending) return;

        const frame = window.requestAnimationFrame(() => {
            const activeElement = document.activeElement;
            if (activeElement instanceof HTMLElement
                && activeElement !== document.body
                && activeElement.isConnected) return;

            const nextNotification = feedRef.current?.querySelector<HTMLButtonElement>(
                '.notification-list__button:not(:disabled)'
            );
            (nextNotification ?? feedRef.current)?.focus();
        });
        return () => window.cancelAnimationFrame(frame);
    }, [
        lastSelectedNotificationId,
        notificationNavigation.ownsSelection,
        notificationNavigation.pendingNotificationId,
        visibleNotifications
    ]);

    /**
     * 대시보드 알림도 유형 분기 없이 공통 이동 흐름으로 엽니다.
     */
    const handleNotificationSelect = async (notification: NotificationItem) => {
        setLastSelectedNotificationId(notification.notificationId);
        await notificationNavigation.open(notification);
    };

    const isSelecting = notificationNavigation.pendingNotificationId !== null;
    const navigationError = notificationNavigation.feedback?.message;
    const visibleError = isSelecting ? null : navigationError ?? readAllError?.message ?? loadErrorMessage;
    const retryNotification = findNotificationForRetry(
        notifications,
        notificationNavigation.feedback?.retryNotificationId
    );

    return (
        <div
            ref={feedRef}
            className="dashboard-notification-feed"
            tabIndex={-1}
            aria-label="현재 제작팀 알림 피드"
        >
            {isSelecting && (
                <p className="dashboard-notification-feed__feedback" role="status">
                    알림 대상을 확인하는 중입니다.
                </p>
            )}
            {visibleError && (
                <div
                    className="dashboard-notification-feed__feedback dashboard-notification-feed__feedback--error"
                    role="alert"
                >
                    <p>{visibleError}</p>
                    {(retryNotification || !navigationError) && (
                        <button
                            type="button"
                            onClick={() => {
                                if (retryNotification) {
                                    void handleNotificationSelect(retryNotification);
                                } else if (readAllError) {
                                    void readAllNotifications(readAllError.workspaceId);
                                } else {
                                    void refreshNotifications();
                                }
                            }}
                        >
                            다시 시도
                        </button>
                    )}
                </div>
            )}
            {!isLoading && !loadErrorMessage && (
                <p className="dashboard-notification-feed__summary">
                    현재 제작팀의 읽지 않은 알림이{' '}
                    <strong>{workspaceUnreadNotifications.length}개</strong> 있습니다.
                </p>
            )}

            <NotificationList
                notifications={visibleNotifications}
                isLoading={isLoading}
                updatingNotificationIds={updatingNotificationIds}
                pendingNotificationId={notificationNavigation.pendingNotificationId}
                isReadingAll={isReadingAll}
                errorMessage={null}
                emptyMessage="새로운 알림이 없습니다."
                onNotificationSelect={handleNotificationSelect}
            />
        </div>
    );
}

export default DashboardNotifications;
