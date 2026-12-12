import {
    useCallback,
    useEffect,
    useMemo,
    useRef,
    useState,
    type ReactNode
} from 'react';

import {
    getNotifications,
    markAllNotificationsAsRead,
    markNotificationAsRead,
    type NotificationItem
} from '../api/notifications/notifications';
import { useAuth } from './AuthContext';
import {
    NotificationContext,
    type NotificationReadAllError
} from './notificationContextStore';

type NotificationProviderProps = {
    children: ReactNode;
};

/**
 * 인증 화면 전역에서 사용할 알림 목록과 읽음 상태를 관리합니다.
 * 최초 조회 결과를 헤더와 대시보드가 공유하여 중복 요청을 피합니다.
 * 읽음 API가 성공하면 로컬 상태도 함께 변경해 배지와 목록을 즉시 동기화합니다.
 */
function NotificationProvider({ children }: NotificationProviderProps) {
    const { user } = useAuth();
    // 계정 전환 시 이전 계정의 지연 응답이 새 목록에 반영되지 않도록 상태의 수명을 분리합니다.
    return <UserNotifications key={user?.userId} userId={user?.userId}>{children}</UserNotifications>;
}

/** 한 계정의 알림 조회와 읽음 요청을 관리합니다. */
function UserNotifications({ userId, children }: NotificationProviderProps & { userId?: number }) {
    const [notifications, setNotifications] = useState<NotificationItem[]>([]);
    const [isLoading, setIsLoading] = useState(true);
    const [updatingNotificationIds, setUpdatingNotificationIds] =
        useState<Set<number>>(() => new Set());
    const [isReadingAll, setIsReadingAll] = useState(false);
    const [loadErrorMessage, setLoadErrorMessage] = useState<string | null>(null);
    const [readAllError, setReadAllError] =
        useState<NotificationReadAllError | null>(null);
    const latestRefresh = useRef(0);
    const pendingReads = useRef(new Map<number, Promise<boolean>>());

    /**
     * 읽음 항목을 포함한 최근 알림을 다시 조회합니다.
     * 공통 Drawer의 전체 필터를 지원하기 위해 unreadOnly를 false로 지정합니다.
     * 실패하면 기존 목록 대신 명확한 오류 상태를 화면에 제공합니다.
     */
    const refreshNotifications = useCallback(async () => {
        const request = ++latestRefresh.current;
        if (userId === undefined) {
            setIsLoading(false);
            return;
        }
        try {
            setIsLoading(true);
            setLoadErrorMessage(null);

            const response = await getNotifications(userId, {
                unreadOnly: false,
                limit: 100
            });
            if (request !== latestRefresh.current) return;

            if (!response.success) {
                setNotifications([]);
                setLoadErrorMessage(response.message);
                return;
            }

            // 읽음 요청보다 먼저 시작한 목록 응답이 성공한 읽음 상태를 되돌리지 않게 합니다.
            setNotifications(current => {
                const readIds = new Set(current.filter(item => item.read).map(item => item.notificationId));
                return response.data.notifications.map(item =>
                    !item.read && readIds.has(item.notificationId) ? { ...item, read: true } : item
                );
            });
        } catch (error) {
            if (request !== latestRefresh.current) return;
            console.error(error);
            setNotifications([]);
            setLoadErrorMessage('알림 정보를 불러오지 못했습니다.');
        } finally {
            if (request === latestRefresh.current) setIsLoading(false);
        }
    }, [userId]);

    // 공통 레이아웃 최초 조회와 Mock 작업 변경 이벤트를 같은 새로고침 흐름으로 처리합니다.
    useEffect(() => {
        const handleNotificationsChanged = () => void refreshNotifications();
        void refreshNotifications();
        window.addEventListener('yms:notifications-changed', handleNotificationsChanged);
        return () => {
            latestRefresh.current += 1;
            window.removeEventListener('yms:notifications-changed', handleNotificationsChanged);
        };
    }, [refreshNotifications]);

    /**
     * 알림 한 건을 서버에 읽음 처리하고 해당 ID만 처리 중 상태로 관리합니다.
     * 동일한 ID의 요청을 공유하며 실패 안내는 선택을 시작한 화면에서 처리합니다.
     */
    const readNotification = useCallback((notificationId: number) => {
        if (userId === undefined) return Promise.resolve(false);
        const reads = pendingReads.current;
        const currentRequest = reads.get(notificationId);
        if (currentRequest) return currentRequest;

        setUpdatingNotificationIds(currentIds => new Set(currentIds).add(notificationId));
        const request = markNotificationAsRead(userId, notificationId).then(response => {
            if (!response.success) return false;
            // 두 화면이 같은 객체 변경을 감지하도록 새 배열과 새 항목을 생성합니다.
            setNotifications(currentNotifications =>
                currentNotifications.map(notification =>
                    notification.notificationId === notificationId
                        ? { ...notification, read: true }
                        : notification
                )
            );

            return true;
        }).catch(() => false).finally(() => {
            reads.delete(notificationId);
            // 완료된 ID만 제거하여 동시에 처리 중인 다른 알림 상태를 보존합니다.
            setUpdatingNotificationIds(currentIds => {
                const nextIds = new Set(currentIds);
                nextIds.delete(notificationId);
                return nextIds;
            });
        });
        reads.set(notificationId, request);
        return request;
    }, [userId]);

    /**
     * 전체 또는 특정 Workspace의 미확인 알림을 한 번에 읽음 처리합니다.
     * API 범위와 같은 조건으로 로컬 항목을 변경해 응답 직후 배지를 갱신합니다.
     * 단건 처리 상태와 분리하여 전체 읽음 버튼과 목록만 필요한 동안 잠급니다.
     */
    const readAllNotifications = useCallback(async (workspaceId?: number) => {
        if (userId === undefined) return false;
        try {
            setIsReadingAll(true);
            setReadAllError(null);

            const response = await markAllNotificationsAsRead(userId, workspaceId);

            if (!response.success) {
                setReadAllError({ message: response.message, workspaceId });
                return false;
            }

            // workspaceId가 없으면 Workspace 초대 등 전역 알림도 함께 처리합니다.
            setNotifications(currentNotifications =>
                currentNotifications.map(notification => {
                    const isTarget = workspaceId === undefined
                        || notification.workspaceId === workspaceId;

                    return isTarget && !notification.read
                        ? { ...notification, read: true }
                        : notification;
                })
            );

            return true;
        } catch (error) {
            console.error(error);
            setReadAllError({
                message: '알림을 모두 읽음 처리하지 못했습니다.',
                workspaceId
            });
            return false;
        } finally {
            setIsReadingAll(false);
        }
    }, [userId]);

    // 읽지 않은 개수는 목록에서 파생하여 별도 상태와 불일치할 가능성을 없앱니다.
    const unreadCount = useMemo(
        () => notifications.filter(notification => !notification.read).length,
        [notifications]
    );

    return (
        <NotificationContext
            value={{
                notifications,
                unreadCount,
                isLoading,
                updatingNotificationIds,
                isReadingAll,
                loadErrorMessage,
                readAllError,
                refreshNotifications,
                readNotification,
                readAllNotifications
            }}
        >
            {children}
        </NotificationContext>
    );
}

export default NotificationProvider;
