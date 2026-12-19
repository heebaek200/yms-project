import type { NotificationItem, NotificationsData, NotificationsRequest } from '../notifications/notifications';
import { requestApiWithoutData } from '../client';
import { read } from './request';

type Cursor = { timestamp: string; notificationId: number };
type Page = NotificationsData & { nextCursor: Cursor | null };
type Snapshot = Page & { isLoading: boolean; loadErrorMessage: string | null };
const empty: Snapshot = { notifications: [], unreadCount: 0, nextCursor: null, isLoading: true, loadErrorMessage: null };

/** 인증된 수신자의 단건 또는 범위 읽음을 처리한다. */
export function markRead(id?: number, workspaceId?: number) {
    return requestApiWithoutData({
        method: 'PATCH', url: id === undefined ? '/notifications/read-all' : '/notifications/' + id + '/read',
        params: workspaceId === undefined ? undefined : { workspaceId }
    });
}

/** 필터마다 독립된 커서와 서버의 전체 미확인 수를 유지한다. */
export class NotificationFeed {
    private state = empty;
    private listeners = new Set<() => void>();
    private sequence = 0;
    private queued = new Set<number>();
    private loading = false;
    private failedCursor: Cursor | null = null;
    private readonly query: NotificationsRequest;
    private readonly fetchPage: (query: NotificationsRequest) => Promise<Page>;

    constructor(query: NotificationsRequest, fetchPage = (params: NotificationsRequest) => read<Page>('/notifications', params)) {
        this.query = query;
        this.fetchPage = fetchPage;
    }

    snapshot = () => this.state;
    subscribe = (listener: () => void) => {
        this.listeners.add(listener);
        return () => { this.listeners.delete(listener); };
    };

    private update(patch: Partial<Snapshot>) {
        this.state = { ...this.state, ...patch };
        this.listeners.forEach(listener => listener());
    }

    /** 커밋된 이벤트를 ID로 모아 조회 중 도착한 알림을 다음 스냅샷에 반영한다. */
    receive = (item: Pick<NotificationItem, 'workspaceId' | 'notificationId'>) => {
        if (this.query.workspaceId !== undefined && item.workspaceId !== this.query.workspaceId) return;
        if (this.state.notifications.some(row => row.notificationId === item.notificationId)) return;
        this.queued.add(item.notificationId);
        if (!this.loading) void this.refresh();
    };

    retry = () => this.load(this.failedCursor);
    refresh = () => this.load(null);
    more = () => {
        if (this.state.nextCursor && !this.state.isLoading) return this.load(this.state.nextCursor);
    };

    /** 구독 해제 이전에 시작한 요청이 재접속 후 결과를 덮어쓰지 않도록 한다. */
    cancel = () => { ++this.sequence; this.loading = false; this.queued.clear(); };

    private async load(cursor: Cursor | null) {
        const sequence = ++this.sequence;
        this.loading = true;
        if (!cursor) this.queued.clear();
        this.update({ isLoading: true, loadErrorMessage: null });
        try {
            const params = cursor ? { ...this.query, beforeTimestamp: cursor.timestamp,
                beforeNotificationId: cursor.notificationId } : this.query;
            const page = await this.fetchPage(params);
            if (sequence !== this.sequence) return;
            const items = new Map<number, NotificationItem>();
            if (cursor) this.state.notifications.forEach(item => items.set(item.notificationId, item));
            page.notifications.forEach(item => items.set(item.notificationId, item));
            this.failedCursor = null;
            this.update({ ...page, notifications: [...items.values()], isLoading: false });
            for (const id of items.keys()) this.queued.delete(id);
        } catch {
            if (sequence !== this.sequence) return;
            this.failedCursor = cursor;
            this.update({ isLoading: false, loadErrorMessage: '알림을 불러오지 못했습니다. 다시 시도해 주세요.' });
        } finally {
            if (sequence === this.sequence) {
                this.loading = false;
                if (this.queued.size) void this.refresh();
            }
        }
    }
}
