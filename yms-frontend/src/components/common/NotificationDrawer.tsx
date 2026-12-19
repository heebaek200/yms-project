import { useNotificationFeed } from '../../hooks/useNotificationFeed';
import {
    useCallback,
    useEffect,
    useLayoutEffect,
    useRef,
    useState
} from 'react';

import type { NotificationItem } from '../../api/notifications/notifications';
import { useNotifications } from '../../hooks/useNotifications';
import { useNotificationNavigation } from '../../hooks/useNotificationNavigation';
import { findNotificationForRetry } from '../../navigation/selectNotification';
import CloseIcon from './CloseIcon';
import NotificationList from './NotificationList';

import './NotificationDrawer.css';

type NotificationDrawerProps = {
    onDismiss: () => void;
    onNavigationSuccess: () => void;
};

type NotificationFilter = 'ALL' | 'UNREAD';

const FOCUSABLE_SELECTOR = [
    'a[href]',
    'button:not([disabled])',
    'input:not([disabled])',
    'select:not([disabled])',
    'textarea:not([disabled])',
    '[tabindex]:not([tabindex="-1"])'
].join(',');

/**
 * 헤더에서 열리는 공통 알림 Drawer를 렌더링합니다.
 * 전체와 읽지 않음 필터를 제공하고 모든 유형을 공통 알림 이동 규칙으로 처리합니다.
 * 닫기와 성공 이동의 포커스 복원을 분리하여 목적지 포커스를 보존합니다.
 */
function NotificationDrawer({ onDismiss, onNavigationSuccess }: NotificationDrawerProps) {
    const notificationNavigation = useNotificationNavigation();
    const { cancel } = notificationNavigation;
    const {
        revision, listeners, updatingNotificationIds, isReadingAll, readAllError, readAllNotifications
    } = useNotifications();
    const [filter, setFilter] = useState<NotificationFilter>('ALL');
    const [lastSelectedNotificationId, setLastSelectedNotificationId] =
        useState<number | null>(null);
    const drawerRef = useRef<HTMLElement>(null);
    const closeButtonRef = useRef<HTMLButtonElement>(null);

    const handleDismiss = useCallback(() => {
        cancel();
        onDismiss();
    }, [cancel, onDismiss]);

    /**
     * Drawer가 열리면 첫 조작 요소인 닫기 버튼으로 포커스를 이동합니다.
     * 키보드 사용자가 현재 위치와 닫는 방법을 즉시 인지할 수 있게 합니다.
     * Tab은 모달 안에서만 순환하고 Escape는 dismiss 흐름으로 Header 포커스를 복원합니다.
     */
    useEffect(() => {
        const handleKeyDown = (event: KeyboardEvent) => {
            if (event.key === 'Escape' && !event.isComposing) {
                event.preventDefault();
                event.stopPropagation();
                handleDismiss();
                return;
            }

            if (event.key !== 'Tab') return;
            const drawer = drawerRef.current;
            if (!drawer) return;

            const focusableElements = Array.from(
                drawer.querySelectorAll<HTMLElement>(FOCUSABLE_SELECTOR)
            ).filter(element => element.offsetParent !== null);
            if (focusableElements.length === 0) {
                event.preventDefault();
                drawer.focus();
                return;
            }

            const first = focusableElements[0];
            const last = focusableElements[focusableElements.length - 1];
            const activeElement = document.activeElement;
            if (event.shiftKey && (activeElement === first || !drawer.contains(activeElement))) {
                event.preventDefault();
                last.focus();
            } else if (!event.shiftKey && (activeElement === last || !drawer.contains(activeElement))) {
                event.preventDefault();
                first.focus();
            }
        };

        closeButtonRef.current?.focus();
        document.addEventListener('keydown', handleKeyDown, true);

        return () => {
            document.removeEventListener('keydown', handleKeyDown, true);
        };
    }, [handleDismiss]);

    const { notifications, unreadCount, isLoading, loadErrorMessage, refreshNotifications, nextCursor, loadMore } =
        useNotificationFeed(listeners, revision, filter === 'UNREAD', 20);
    const visibleNotifications = notifications;

    /** 처리 중 비활성화되거나 읽음 필터에서 사라진 행의 포커스를 다음 조작점으로 복구합니다. */
    useLayoutEffect(() => {
        if (lastSelectedNotificationId === null || !notificationNavigation.ownsSelection) return;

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

            const nextNotification = drawerRef.current?.querySelector<HTMLButtonElement>(
                '.notification-list__button:not(:disabled)'
            );
            (nextNotification ?? closeButtonRef.current)?.focus();
        });
        return () => window.cancelAnimationFrame(frame);
    }, [
        lastSelectedNotificationId,
        notificationNavigation.ownsSelection,
        notificationNavigation.pendingNotificationId,
        visibleNotifications
    ]);

    /**
     * 모든 알림 유형을 공통 이동 흐름으로 열고 성공한 경우에만 Drawer를 닫습니다.
     */
    const handleNotificationSelect = async (notification: NotificationItem) => {
        setLastSelectedNotificationId(notification.notificationId);
        if (await notificationNavigation.open(notification)) onNavigationSuccess();
    };

    const isSelecting = notificationNavigation.pendingNotificationId !== null;
    const navigationError = notificationNavigation.feedback?.message;
    const contextError = readAllError?.message ?? loadErrorMessage;
    const visibleError = isSelecting ? null : navigationError ?? contextError;
    const retryNotification = findNotificationForRetry(
        notifications,
        notificationNavigation.feedback?.retryNotificationId
    );

    return (
        <>
            <button
                type="button"
                className="notification-drawer__backdrop"
                tabIndex={-1}
                onClick={handleDismiss}
                aria-label="알림 창 닫기"
            />

            <aside
                ref={drawerRef}
                className="notification-drawer"
                role="dialog"
                aria-modal="true"
                aria-labelledby="notification-drawer-title"
                tabIndex={-1}
            >
                <header className="notification-drawer__header">
                    <div>
                        <h2 id="notification-drawer-title">
                            알림
                        </h2>
                        <p>읽지 않은 알림 {unreadCount}개</p>
                    </div>

                    <button
                        ref={closeButtonRef}
                        type="button"
                        className="notification-drawer__close"
                        onClick={handleDismiss}
                        aria-label="알림 창 닫기"
                    >
                        <CloseIcon />
                    </button>
                </header>

                <div className="notification-drawer__toolbar">
                    <div className="notification-drawer__filters" aria-label="알림 필터">
                        <button
                            type="button"
                            className={filter === 'ALL'
                                ? 'notification-drawer__filter notification-drawer__filter--active'
                                : 'notification-drawer__filter'
                            }
                            onClick={() => setFilter('ALL')}
                            aria-pressed={filter === 'ALL'}
                        >
                            전체
                        </button>

                        <button
                            type="button"
                            className={filter === 'UNREAD'
                                ? 'notification-drawer__filter notification-drawer__filter--active'
                                : 'notification-drawer__filter'
                            }
                            onClick={() => setFilter('UNREAD')}
                            aria-pressed={filter === 'UNREAD'}
                        >
                            읽지 않음
                        </button>
                    </div>

                    <button
                        type="button"
                        className="notification-drawer__read-all"
                        disabled={
                            unreadCount === 0
                            || isReadingAll
                            || notificationNavigation.pendingNotificationId !== null
                            || updatingNotificationIds.size > 0
                        }
                        onClick={() => {
                            void readAllNotifications();
                        }}
                    >
                        모두 읽음
                    </button>
                </div>

                <div className="notification-drawer__content">
                    {isSelecting && (
                        <p className="notification-drawer__feedback" role="status">
                            알림 대상을 확인하는 중입니다.
                        </p>
                    )}
                    {visibleError && (
                        <div
                            className="notification-drawer__feedback notification-drawer__feedback--error"
                            role="alert"
                        >
                            <p>{visibleError}</p>
                            {(retryNotification || (!navigationError && contextError)) && (
                                <button
                                    type="button"
                                    className="notification-drawer__retry"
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
                    <NotificationList
                        notifications={visibleNotifications}
                        isLoading={isLoading && notifications.length === 0}
                        updatingNotificationIds={updatingNotificationIds}
                        pendingNotificationId={notificationNavigation.pendingNotificationId}
                        isReadingAll={isReadingAll}
                        errorMessage={null}
                        emptyMessage={filter === 'UNREAD'
                            ? '읽지 않은 알림이 없습니다.'
                            : '알림이 없습니다.'
                        }
                        onNotificationSelect={handleNotificationSelect}
                    />
                    {nextCursor && <button type="button" className="notification-drawer__filter"
                        disabled={isLoading} onClick={() => void loadMore()}>이전 알림 더 보기</button>}
                </div>
            </aside>
        </>
    );
}

export default NotificationDrawer;
