import { useCallback, useContext, useEffect, useRef, useState, type ReactNode } from 'react';
import { RealtimeContext } from '../chat/chatContext';
import { markRead } from '../api/rest/notifications';
import { useNotificationFeed } from '../hooks/useNotificationFeed';
import { NotificationContext, type NotificationEvent, type NotificationListeners, type NotificationReadAllError } from './notificationContextStore';

/** 하나의 전역 알림 구독에서 헤더·Drawer·대시보드의 조회를 함께 갱신한다. */
export default function NotificationProvider({ children }: { children: ReactNode }) {
    const socket = useContext(RealtimeContext);
    const [revision, setRevision] = useState(0);
    const [listeners] = useState<NotificationListeners>(() => new Set());
    const { unreadCount } = useNotificationFeed(listeners, revision, false, 1);
    const [updatingNotificationIds, setUpdatingNotificationIds] = useState<Set<number>>(() => new Set());
    const [isReadingAll, setIsReadingAll] = useState(false);
    const [readAllError, setReadAllError] = useState<NotificationReadAllError | null>(null);
    const pending = useRef(new Map<number, Promise<boolean>>());
    const channel = useRef<BroadcastChannel | null>(null);
    const refresh = useCallback(() => setRevision(value => value + 1), []);

    useEffect(() => {
        const stop = socket?.subscribe({
            destination: '/user/queue/notifications', ready: refresh, message: body => {
                const event = body as NotificationEvent | { success: true; type: 'CHAT_READ' };
                if (!event.success) return;
                if ('type' in event) {
                    // 다른 탭이나 제작팀에서 읽은 경우에도 전역 배지와 각 필터를 함께 갱신한다.
                    if (event.type === 'CHAT_READ') refresh();
                } else if (Number.isSafeInteger(event.notificationId)) {
                    listeners.forEach(listener => listener(event));
                }
            },
            rejected: () => socket.reconnect()
        });
        // 알림 단건·전체 읽음은 채팅 읽음과 달리 별도 서버 이벤트가 없어 탭 사이에 재조회를 요청한다.
        const bus = typeof BroadcastChannel === 'function' ? new BroadcastChannel('yms-notification-read') : null;
        channel.current = bus;
        if (bus) bus.onmessage = refresh;
        window.addEventListener('focus', refresh);
        return () => {
            stop?.();
            window.removeEventListener('focus', refresh);
            channel.current = null;
            bus?.close();
        };
    }, [socket, refresh, listeners]);

    const changed = useCallback(() => {
        refresh();
        channel.current?.postMessage('refresh');
    }, [refresh]);

    /** 중복 선택 시 같은 읽음 결과를 공유하고 실패하면 이동하지 않는다. */
    const readNotification = useCallback((id: number) => {
        const existing = pending.current.get(id);
        if (existing) return existing;
        const request = markRead(id).then(() => {
            changed();
            return true;
        }).catch(() => false).finally(() => {
            pending.current.delete(id);
            setUpdatingNotificationIds(new Set(pending.current.keys()));
        });
        pending.current.set(id, request);
        setUpdatingNotificationIds(new Set(pending.current.keys()));
        return request;
    }, [changed]);

    const readAllNotifications = useCallback(async (workspaceId?: number) => {
        setIsReadingAll(true);
        setReadAllError(null);
        try {
            await markRead(undefined, workspaceId);
            changed();
            return true;
        } catch {
            setReadAllError({ message: '알림을 모두 읽음 처리하지 못했습니다.', workspaceId });
            return false;
        } finally {
            setIsReadingAll(false);
        }
    }, [changed]);

    return <NotificationContext value={{
        revision, listeners, unreadCount, updatingNotificationIds, isReadingAll, readAllError, readNotification, readAllNotifications
    }}>{children}</NotificationContext>;
}
