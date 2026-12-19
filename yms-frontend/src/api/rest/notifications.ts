import type { NotificationItem, NotificationsData, NotificationsRequest } from '../notifications/notifications';
import { requestApiWithoutData } from '../client';
import { read } from './request';

type Cursor = { timestamp: string; notificationId: number };
export type InboxChange = { success: true; type: 'CHAT_READ' | 'CHAT_ACCESS_LOST' };
type Page = NotificationsData & { nextCursor: Cursor | null };
type Snapshot = Page & { isLoading: boolean; loadErrorMessage: string | null };
const empty: Snapshot = { notifications: [], unreadCount: 0, nextCursor: null, isLoading: true, loadErrorMessage: null };
const loadFailure = '알림을 불러오지 못했습니다. 다시 시도해 주세요.';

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
    private syncPending = false;
    private loading = false;
    private expanded = false;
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
    receive = (item: Pick<NotificationItem, 'workspaceId' | 'notificationId'> | InboxChange) => {
        if ('type' in item) {
            // 전체 배지와 필터별 목록 모두 재조회하되 진행 중인 더 보기의 응답을 먼저 합친다.
            this.synchronize();
            return;
        }
        if (this.query.workspaceId !== undefined && item.workspaceId !== this.query.workspaceId) return;
        if (this.state.notifications.some(row => row.notificationId === item.notificationId)) return;
        this.queued.add(item.notificationId);
        if (!this.loading) void this.refresh();
    };

    /** 조회 중 들어온 여러 갱신 신호를 마지막 응답 이후 한 번의 재조회로 합친다. */
    synchronize = () => {
        if (this.loading) this.syncPending = true;
        else void this.refresh();
    };

    retry = () => this.load(this.failedCursor);
    refresh = () => this.load(null);
    more = () => {
        if (this.state.nextCursor && !this.state.isLoading) {
            this.expanded = true;
            return this.load(this.state.nextCursor);
        }
    };

    /** 구독 해제 이전에 시작한 요청이 재접속 후 결과를 덮어쓰지 않도록 한다. */
    cancel = () => {
        ++this.sequence;
        this.loading = false;
        this.syncPending = false;
        this.queued.clear();
    };

    private async load(cursor: Cursor | null) {
        const sequence = ++this.sequence;
        this.loading = true;
        if (!cursor) {
            this.queued.clear();
            this.syncPending = false;
        }
        this.update({ isLoading: true, loadErrorMessage: null });
        try {
            // 더 보기를 사용한 목록만 이전 끝까지 재조회한다. 읽음 필터에서 빠진 항목도 제거한다.
            const boundary = !cursor && this.expanded ? this.state.notifications.at(-1) : undefined;
            const items = new Map<number, NotificationItem>();
            if (cursor) this.state.notifications.forEach(item => items.set(item.notificationId, item));
            let next = cursor;
            let page: Page;
            do {
                const params = next ? { ...this.query, beforeTimestamp: next.timestamp,
                    beforeNotificationId: next.notificationId } : this.query;
                page = await this.fetchPage(params);
                if (sequence !== this.sequence) return;
                for (const item of page.notifications) {
                    items.set(item.notificationId, item);
                    if (item.notificationId === boundary?.notificationId) break;
                }
                next = page.nextCursor;
                if (!boundary) break;
                if (items.has(boundary.notificationId)) {
                    next = this.state.nextCursor;
                    break;
                }
                if (!next) break;
                // 기존 경계가 읽음 처리됐을 때 그보다 오래된 페이지까지 계속 조회하지 않는다.
                const delta = Date.parse(next.timestamp) - Date.parse(boundary.timestamp);
                if (delta < 0 || (delta === 0 && next.notificationId <= boundary.notificationId)) break;
            } while (next);
            // 자동 동기화가 더 보기 실패를 지우지 않도록 최신 목록의 다음 커서에서 재시도한다.
            this.failedCursor = !cursor && this.failedCursor ? next : null;
            this.update({ ...page, nextCursor: next, notifications: [...items.values()], isLoading: false,
                loadErrorMessage: this.failedCursor ? loadFailure : null });
            for (const id of items.keys()) this.queued.delete(id);
        } catch {
            if (sequence !== this.sequence) return;
            this.failedCursor = cursor;
            this.update({ isLoading: false, loadErrorMessage: loadFailure });
        } finally {
            if (sequence === this.sequence) {
                this.loading = false;
                if (this.syncPending || this.queued.size) void this.refresh();
            }
        }
    }
}
