import { useEffect, useMemo, useSyncExternalStore } from 'react';
import type { NotificationListeners } from '../contexts/notificationContextStore';
import { NotificationFeed } from '../api/rest/notifications';

/** 화면의 제작팀·필터를 바꾸면 별도 목록으로 교체하고 이전 조회 결과를 폐기한다. */
export function useNotificationFeed(listeners: NotificationListeners, revision: number, unreadOnly: boolean, limit: number, workspaceId?: number) {
    const feed = useMemo(() => new NotificationFeed({ workspaceId, unreadOnly, limit }), [workspaceId, unreadOnly, limit]);
    const page = useSyncExternalStore(feed.subscribe, feed.snapshot);
    useEffect(() => {
        listeners.add(feed.receive);
        return () => {
            listeners.delete(feed.receive);
            feed.cancel();
        };
    }, [feed, listeners]);
    useEffect(() => { feed.synchronize(); }, [feed, revision]);
    return { ...page, refreshNotifications: feed.retry, loadMore: feed.more };
}
