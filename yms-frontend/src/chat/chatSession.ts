import type {
    ChatAdapter, ChatConnectionStatus, ChatMessage, ChatReadState, ChatRoom, ChatRoomEvent, ChatScope, ChatSendRequest
} from './chatAdapter';

type RoomSummary = Omit<ChatRoom, 'unreadCount'> & { unreadCount: number | null };
type PendingMessage = ChatSendRequest & { error?: string; confirmed?: true };
type MessageOperation = 'initial' | 'older' | 'recover' | 'read';

export type ChatRoomState = {
    room: RoomSummary | null;
    access: 'unknown' | 'checking' | 'allowed' | 'denied';
    roomError: string | null;
    messages: ChatMessage[];
    loaded: boolean;
    before: number | null;
    loading: 'initial' | 'older' | 'recover' | null;
    errors: Partial<Record<MessageOperation, string>>;
    pending: PendingMessage[];
    draft: string;
    connection: ChatConnectionStatus;
    hasGap: boolean;
};

const EMPTY: ChatRoomState = {
    room: null, access: 'unknown', roomError: null, messages: [], loaded: false,
    before: null, loading: null, errors: {}, pending: [], draft: '', connection: 'connecting', hasGap: false
};

type RoomRuntime = {
    revision: number;
    requestId: number;
    viewers: number;
    unsubscribe?: () => void;
    buffer: Map<number, ChatMessage>;
    reading: boolean;
    desiredRead: number;
};

/** Reusable state scoped to one authenticated workspace selection. */
export class ChatSession {
    private rooms = new Map<number, ChatRoomState>();
    private runtime = new Map<number, RoomRuntime>();
    private listeners = new Set<() => void>();
    private connection: ChatConnectionStatus = 'connecting';
    private connectedBefore = false;
    private epoch = 0;
    private cleanup: (() => void)[] = [];
    private summaryListeners = new Set<() => void>();
    private listRevision = 0;
    private listRequestId = 0;
    readonly scope: ChatScope;
    private readonly adapter: ChatAdapter;

    constructor(scope: ChatScope, adapter: ChatAdapter) {
        this.scope = scope;
        this.adapter = adapter;
    }

    /** Opens the workspace-wide summary and connection subscriptions. */
    start() {
        if (this.cleanup.length) return;
        this.cleanup = [
            this.adapter.subscribeRooms(event => this.onRoomEvent(event), () => {
                this.listRevision += 1;
                this.rooms.forEach((_, id) => this.deny(id));
            }),
            this.adapter.subscribeConnection(status => this.onConnection(status))
        ];
    }

    /** Discards the workspace selection and all outstanding operations. */
    stop() {
        this.epoch += 1;
        this.cleanup.splice(0).reverse().forEach(dispose => dispose());
        this.runtime.forEach(item => item.unsubscribe?.());
        this.rooms.clear();
        this.runtime.clear();
        this.connection = 'connecting';
        this.connectedBefore = false;
    }

    subscribe = (listener: () => void) => {
        this.listeners.add(listener);
        return () => { this.listeners.delete(listener); };
    };

    /** Notifies list consumers even for rooms outside the current search/page. */
    subscribeRoomChanges(listener: () => void) {
        this.summaryListeners.add(listener);
        return () => { this.summaryListeners.delete(listener); };
    }

    /** Returns the current page without allowing responses from an old scope. */
    async listRooms(query?: Parameters<ChatAdapter['listRooms']>[0]) {
        const epoch = this.epoch;
        const revision = this.listRevision;
        const requestId = ++this.listRequestId;
        const response = await this.adapter.listRooms(query);
        if (epoch !== this.epoch || revision !== this.listRevision || requestId !== this.listRequestId) return null;
        if (response.success) {
            for (const room of response.data.items) {
                const { access } = this.getRoom(room.projectId);
                // A page supplies summaries but cannot clear a room's access recheck.
                if (access === 'checking' || access === 'denied') continue;
                this.mergeSummary(room.projectId, room, access === 'unknown' ? room : undefined);
                this.reconcileUnread(room.projectId);
            }
        }
        return response;
    }

    getRoom(projectId: number) {
        return this.rooms.get(projectId) ?? EMPTY;
    }

    /** 화면이 다시 열려도 같은 탭·제작팀·방의 입력만 복원하고 권한 회수 시 함께 지운다. */
    setDraft(projectId: number, draft: string) {
        if (this.getRoom(projectId).access === 'allowed') this.patch(projectId, { draft });
    }

    /** Returns a list-level status without exposing rooms whose access is being rechecked. */
    getClosedRoomAccessStatus(openProjectId: number | null) {
        let checking = false;
        for (const [projectId, room] of this.rooms) {
            if (projectId === openProjectId || room.access !== 'checking') continue;
            if (room.roomError !== null) return 'failed';
            checking = true;
        }
        return checking ? 'checking' : 'idle';
    }

    /** Retries failed closed rooms with the same authority and request guards as an open room. */
    retryClosedRoomAccess(openProjectId: number | null) {
        const retries = [];
        for (const [projectId, room] of this.rooms) {
            if (projectId !== openProjectId && room.access === 'checking' && room.roomError !== null) {
                retries.push(this.refreshRoom(projectId, true));
            }
        }
        return Promise.all(retries);
    }

    /** Loads a trusted access/archived snapshot and ignores superseded requests. */
    async refreshRoom(projectId: number, verifyAccess = false) {
        const runtime = this.getRuntime(projectId);
        const epoch = this.epoch;
        const requestId = ++runtime.requestId;
        const before = this.getRoom(projectId);
        const checking = verifyAccess || before.access !== 'allowed';
        if (verifyAccess) this.invalidate(projectId, runtime);
        if (checking) this.patch(projectId, { access: 'checking', roomError: null });
        const response = await this.adapter.getRoom(projectId);
        if (epoch !== this.epoch || requestId !== runtime.requestId) return;

        if (!response.success) {
            if (['FORBIDDEN_CHAT_ACCESS', 'FORBIDDEN_WORKSPACE_ACCESS', 'PROJECT_NOT_FOUND'].includes(response.errorCode)) this.deny(projectId);
            else this.patch(projectId, { roomError: response.message });
            return;
        }

        this.mergeSummary(projectId, response.data, response.data);
        this.patch(projectId, { access: 'allowed', roomError: null });
        if (runtime.viewers && this.connection === 'connected') {
            this.connectRoom(projectId, runtime);
            const current = this.getRoom(projectId);
            if (!current.loaded || current.hasGap) void this.loadLatest(projectId);
        }
        this.summaryListeners.forEach(listener => listener());
    }

    /** Subscribes to bodies only while this room has an open conversation. */
    openRoom(projectId: number, verifyAccess = false) {
        const runtime = this.getRuntime(projectId);
        runtime.viewers += 1;
        if (!verifyAccess && this.getRoom(projectId).access === 'allowed' && this.connection === 'connected') {
            this.connectRoom(projectId, runtime);
            void this.loadLatest(projectId);
        } else {
            void this.refreshRoom(projectId, verifyAccess);
        }
        return () => {
            runtime.viewers -= 1;
            if (!runtime.viewers) {
                this.invalidate(projectId, runtime);
            }
        };
    }

    /** Fetches a recent page and fills the gap up to the last confirmed position. */
    async loadLatest(projectId: number) {
        const state = this.getRoom(projectId);
        if (state.loading || state.access !== 'allowed' || this.connection !== 'connected') return;
        const runtime = this.getRuntime(projectId);
        const valid = this.operationGuard(runtime);
        const operation = state.loaded ? 'recover' : 'initial';
        const anchor = state.messages.at(-1)?.chatMessageId;
        this.patch(projectId, {
            loading: operation, hasGap: true,
            errors: { ...state.errors, [operation]: undefined }
        });
        const recent: ChatMessage[] = [];
        let before: number | null | undefined;
        do {
            const response = await this.adapter.getMessages(projectId, { beforeMessageId: before ?? undefined });
            if (!valid()) return;
            if (!response.success) {
                this.failOperation(projectId, operation, response.errorCode, response.message);
                return;
            }
            recent.push(...response.data.messages);
            before = response.data.nextBeforeMessageId;
            if (anchor === undefined || response.data.messages.some(message => message.chatMessageId <= anchor)) break;
        } while (before !== null);

        const current = this.getRoom(projectId);
        const merged = this.mergeMessages(current.messages, recent);
        for (const message of merged) runtime.buffer.delete(message.chatMessageId);
        this.patch(projectId, {
            messages: merged, loaded: true,
            pending: this.reconcilePending(projectId, current.pending, recent),
            before: current.loaded && current.messages.length ? current.before : before ?? null,
            loading: null, hasGap: false
        });
        this.drainMessages(projectId, runtime);
    }

    /** Fetches older history without changing the live recovery position. */
    async loadOlder(projectId: number) {
        const state = this.getRoom(projectId);
        if (state.access !== 'allowed' || state.loading || state.before === null || state.hasGap) return;
        const runtime = this.getRuntime(projectId);
        const valid = this.operationGuard(runtime);
        this.patch(projectId, { loading: 'older', errors: { ...state.errors, older: undefined } });
        const response = await this.adapter.getMessages(projectId, { beforeMessageId: state.before });
        if (!valid()) return;
        if (!response.success) {
            this.failOperation(projectId, 'older', response.errorCode, response.message);
            this.drainMessages(projectId, runtime);
            return;
        }
        const current = this.getRoom(projectId);
        this.patch(projectId, {
            messages: this.mergeMessages(current.messages, response.data.messages),
            pending: this.reconcilePending(projectId, current.pending, response.data.messages),
            before: response.data.nextBeforeMessageId, loading: null
        });
        this.drainMessages(projectId, runtime);
    }

    /** Queues the largest visible read target and serializes read writes per room. */
    async markVisible(projectId: number, id: number, retry = false) {
        const state = this.getRoom(projectId);
        if (this.connection !== 'connected' || state.access !== 'allowed' || state.hasGap || !state.loaded || !state.messages.some(message => message.chatMessageId === id)) return;
        const runtime = this.getRuntime(projectId);
        runtime.desiredRead = Math.max(runtime.desiredRead, id);
        if (runtime.reading || (!retry && state.errors.read)) return;
        if (runtime.desiredRead <= (state.room?.lastReadMessageId ?? 0)) return;
        const valid = this.operationGuard(runtime);
        runtime.reading = true;
        this.patch(projectId, { errors: { ...state.errors, read: undefined } });
        const response = await this.adapter.markRead(projectId, runtime.desiredRead);
        if (!valid()) return;
        runtime.reading = false;
        if (!response.success) {
            this.failOperation(projectId, 'read', response.errorCode, response.message);
            return;
        }
        this.mergeSummary(projectId, response.data);
        this.reconcileUnread(projectId);
        if (runtime.desiredRead > (this.getRoom(projectId).room?.lastReadMessageId ?? 0)) {
            void this.markVisible(projectId, runtime.desiredRead);
        }
    }

    /** Preserves a failed draft and its client ID for an idempotent retry. */
    async send(projectId: number, message: string, requestId: string = crypto.randomUUID()) {
        const state = this.getRoom(projectId);
        if (state.hasGap || !state.loaded || state.access !== 'allowed' || state.room?.archived !== false || this.connection !== 'connected') return;
        const body = message.trim();
        if (!body || body.length > 2000) return;
        const clientMessageId = requestId.toLowerCase();
        const existing = state.pending.find(item => item.clientMessageId === clientMessageId);
        if (existing && (!existing.error || existing.message !== body)) return;
        const valid = this.operationGuard(this.getRuntime(projectId));
        const request = { clientMessageId, message: body };
        this.patch(projectId, {
            draft: existing || state.draft !== message ? state.draft : '',
            pending: [...state.pending.filter(item => item.clientMessageId !== clientMessageId), request]
        });
        const response = await this.adapter.send(projectId, request);
        if (!valid()) return;
        const current = this.getRoom(projectId);
        if (response.success) {
            this.receiveMessage(projectId, response.data);
        } else if (['FORBIDDEN_CHAT_ACCESS', 'FORBIDDEN_WORKSPACE_ACCESS', 'PROJECT_NOT_FOUND'].includes(response.errorCode)) {
            this.deny(projectId);
        } else {
            if (current.pending.includes(request)) {
                this.patch(projectId, {
                    pending: current.pending.map(item => item === request ? { ...item, error: response.message } : item)
                });
            }
            if (response.errorCode === 'ARCHIVED_PROJECT_CHAT_SEND_FORBIDDEN') void this.refreshRoom(projectId);
        }
    }

    reconnect() {
        this.adapter.reconnect();
    }

    private getRuntime(projectId: number): RoomRuntime {
        let runtime = this.runtime.get(projectId);
        if (!runtime) {
            runtime = { revision: 0, requestId: 0, viewers: 0, buffer: new Map(), reading: false, desiredRead: 0 };
            this.runtime.set(projectId, runtime);
        }
        return runtime;
    }

    private patch(projectId: number, patch: Partial<ChatRoomState>) {
        this.rooms.set(projectId, { ...this.getRoom(projectId), connection: this.connection, ...patch });
        this.listeners.forEach(listener => listener());
    }

    private operationGuard(runtime: RoomRuntime) {
        const epoch = this.epoch;
        const revision = runtime.revision;
        return () => epoch === this.epoch && revision === runtime.revision;
    }

    private invalidate(projectId: number, runtime: RoomRuntime) {
        runtime.revision += 1;
        runtime.unsubscribe?.();
        runtime.unsubscribe = undefined;
        runtime.buffer.clear();
        runtime.reading = false;
        runtime.desiredRead = 0;
        const pending = this.getRoom(projectId).pending.map(item => ({
            ...item, error: item.confirmed ? undefined : item.error ?? '전송 결과를 확인하지 못했습니다. 다시 보내 주세요.'
        }));
        this.patch(projectId, { loading: null, hasGap: true, pending });
    }

    private deny(projectId: number) {
        const runtime = this.getRuntime(projectId);
        runtime.requestId += 1;
        this.invalidate(projectId, runtime);
        this.patch(projectId, { ...EMPTY, connection: this.connection, access: 'denied' });
        this.summaryListeners.forEach(listener => listener());
    }

    private onRoomEvent(event: ChatRoomEvent) {
        if (event.workspaceId !== this.scope.workspaceId) return;
        this.listRevision += 1;
        const { projectId } = event;
        if (event.type !== 'ROOM_UPDATED') {
            void this.refreshRoom(projectId, event.type === 'ROOM_REMOVED');
        } else if (this.getRoom(projectId).access === 'allowed') {
            this.mergeSummary(projectId, event.room);
            this.reconcileUnread(projectId);
        }
        this.summaryListeners.forEach(listener => listener());
    }

    private onConnection(status: ChatConnectionStatus) {
        if (this.connection === status) return;
        this.connection = status;
        this.listRevision += 1;
        if (status !== 'connected') {
            this.runtime.forEach((runtime, projectId) => {
                runtime.requestId += 1;
                this.invalidate(projectId, runtime);
            });
        }
        if (status === 'connected') {
            this.runtime.forEach((runtime, projectId) => {
                const { access } = this.getRoom(projectId);
                if (runtime.viewers || access === 'allowed' || (this.connectedBefore && access !== 'unknown')) {
                    void this.refreshRoom(projectId, this.connectedBefore);
                }
            });
            this.connectedBefore = true;
            this.summaryListeners.forEach(listener => listener());
        }
        this.rooms.forEach((_, projectId) => this.patch(projectId, {}));
    }

    private connectRoom(projectId: number, runtime: RoomRuntime) {
        if (runtime.unsubscribe) return;
        const valid = this.operationGuard(runtime);
        runtime.unsubscribe = this.adapter.subscribeMessages(projectId, message => {
            if (runtime.viewers && valid()) this.receiveMessage(projectId, message);
        });
    }

    private receiveMessage(projectId: number, message: ChatMessage) {
        const state = this.getRoom(projectId);
        if (state.access !== 'allowed' || message.projectId !== projectId) return;
        const clientId = this.ownClientId(projectId, message);
        const awaitingHistory = state.pending.find(item => item.clientMessageId === clientId && !item.confirmed);
        if (awaitingHistory) {
            // Keep the item visible if an earlier message still needs to be recovered.
            this.patch(projectId, { pending: state.pending.map(item => item === awaitingHistory
                ? { ...item, confirmed: true, error: undefined }
                : item) });
        }
        if (state.room && message.chatMessageId > (state.room.lastMessageId ?? 0)) {
            this.patch(projectId, { room: {
                ...state.room, lastMessageId: message.chatMessageId, lastMessage: message.message,
                lastSenderName: message.senderName, lastMessageAt: message.sentAt, unreadCount: null
            } });
            this.reconcileUnread(projectId);
        }
        const runtime = this.getRuntime(projectId);
        if (state.messages.some(item => item.chatMessageId === message.chatMessageId)) return;
        runtime.buffer.set(message.chatMessageId, message);
        this.drainMessages(projectId, runtime);
    }

    private drainMessages(projectId: number, runtime: RoomRuntime) {
        const state = this.getRoom(projectId);
        if (!state.loaded || state.loading || !runtime.viewers) return;
        const messages = [...state.messages];
        for (const message of [...runtime.buffer.values()].sort((a, b) => a.chatMessageId - b.chatMessageId)) {
            const tail = messages.at(-1)?.chatMessageId ?? null;
            if (tail !== null && message.chatMessageId <= tail) {
                runtime.buffer.delete(message.chatMessageId);
                continue;
            }
            if (message.previousMessageId !== tail) break;
            messages.push(message);
            runtime.buffer.delete(message.chatMessageId);
        }
        const hasGap = runtime.buffer.size > 0;
        this.patch(projectId, { messages, pending: this.reconcilePending(projectId, state.pending, messages), hasGap: state.hasGap || hasGap });
        if (hasGap && !state.errors.recover) void this.loadLatest(projectId);
    }

    /** Resolves drafts only against the same sender and room, independent of message text. */
    private reconcilePending(projectId: number, pending: PendingMessage[], messages: ChatMessage[]) {
        if (!pending.length) return pending;
        const confirmed = new Set(messages.map(message => this.ownClientId(projectId, message)));
        return pending.filter(item => !confirmed.has(item.clientMessageId));
    }

    private ownClientId(projectId: number, message: ChatMessage) {
        if (message.projectId === projectId && message.senderUserId === this.scope.userId) return message.clientMessageId.toLowerCase();
    }

    private mergeMessages(...lists: ChatMessage[][]) {
        const byId = new Map(lists.flat().map(message => [message.chatMessageId, message]));
        return [...byId.values()].sort((a, b) => a.chatMessageId - b.chatMessageId);
    }

    private mergeSummary(projectId: number, incoming: ChatReadState, authority?: ChatRoom) {
        const existing = this.getRoom(projectId).room;
        const base = existing ?? authority;
        if (!base) return;
        const lastMessageId = Math.max(existing?.lastMessageId ?? 0, incoming.lastMessageId ?? 0) || null;
        const lastReadMessageId = Math.max(existing?.lastReadMessageId ?? 0, incoming.lastReadMessageId ?? 0) || null;
        const incomingMatches = incoming.lastMessageId === lastMessageId && incoming.lastReadMessageId === lastReadMessageId;
        const existingMatches = existing?.lastMessageId === lastMessageId && existing.lastReadMessageId === lastReadMessageId;
        const metadata = 'lastMessage' in incoming && incoming.lastMessageId === lastMessageId ? incoming as ChatRoom : base;
        this.patch(projectId, { room: {
            projectId, projectTitle: authority?.projectTitle ?? base.projectTitle, archived: authority?.archived ?? base.archived,
            lastMessageId, lastReadMessageId, lastMessage: metadata.lastMessage,
            lastSenderName: metadata.lastSenderName, lastMessageAt: metadata.lastMessageAt,
            unreadCount: incomingMatches ? incoming.unreadCount : existingMatches ? existing.unreadCount : null
        } });
    }

    private reconcileUnread(projectId: number) {
        const runtime = this.getRuntime(projectId);
        const valid = this.operationGuard(runtime);
        const requestId = runtime.requestId;
        queueMicrotask(() => {
            const state = this.getRoom(projectId);
            if (valid() && runtime.requestId === requestId && state.access === 'allowed' && state.room?.unreadCount === null) {
                void this.refreshRoom(projectId);
            }
        });
    }

    private failOperation(projectId: number, operation: MessageOperation, code: string, message: string) {
        if (['FORBIDDEN_CHAT_ACCESS', 'FORBIDDEN_WORKSPACE_ACCESS', 'PROJECT_NOT_FOUND'].includes(code)) {
            this.deny(projectId);
            return;
        }
        const state = this.getRoom(projectId);
        this.patch(projectId, {
            loading: operation === 'read' ? state.loading : null,
            errors: { ...state.errors, [operation]: message }
        });
    }
}
