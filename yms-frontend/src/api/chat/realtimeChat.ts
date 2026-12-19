import type { ChatAdapter, ChatMessage, ChatRoom, ChatRoomEvent, ChatScope } from '../../chat/chatAdapter';
import type { RealtimeConnection } from '../../realtime/connection';
import type { ApiResponse } from '../types';
import { membershipEvent, send, workspace } from '../rest/request';

const uncertain = {
    success: false, errorCode: 'CHAT_SEND_UNKNOWN', errors: null,
    message: '전송 결과를 확인하지 못했습니다. 다시 보내 주세요.'
} as const;

/** 방 접근 검사는 알림 진입과 대화 복구에서 같은 제작팀 경로를 사용한다. */
export const getChatRoom = (workspaceId: number, project: number) =>
    send<ChatRoom>(workspace(workspaceId) + '/chat-rooms/' + project);

type Result = ApiResponse<ChatMessage> & { projectId: number; clientMessageId: string };

/** 결과 큐와 제작팀 구독이 모두 준비된 뒤 방 목록과 활성 방을 복구한다. */
export function createChatAdapter(scope: ChatScope, socket: RealtimeConnection): ChatAdapter {
    const base = workspace(scope.workspaceId) + '/chat-rooms';
    const pending = new Map<string, (response: ApiResponse<ChatMessage>) => void>();
    const rooms = new Map<number, Promise<boolean>>();
    let summaries = false;
    let results = false;
    let notify: Parameters<ChatAdapter['subscribeConnection']>[0] | undefined;
    const connected = () => { if (summaries && results) notify?.('connected'); };
    const disconnect = () => {
        summaries = results = false;
        notify?.('disconnected');
        pending.forEach(finish => finish(uncertain));
    };
    const denied = () => {
        disconnect();
        window.dispatchEvent(new Event(membershipEvent));
    };

    return {
        listRooms: query => send(base, 'GET', undefined, query),
        getRoom: id => getChatRoom(scope.workspaceId, id),
        async getMessages(id, query) {
            const ready = rooms.get(id);
            if (!ready || !await ready || rooms.get(id) !== ready) {
                return { success: false, errorCode: 'FORBIDDEN_CHAT_ACCESS', message: '대화 접근이 종료되었습니다.', errors: null };
            }
            return send('/projects/' + id + '/messages', 'GET', undefined, query);
        },
        markRead: (id, lastReadMessageId) => send('/projects/' + id + '/messages/read', 'PATCH', { lastReadMessageId }),
        subscribeConnection(listener) {
            notify = listener;
            connected();
            return () => { notify = undefined; };
        },
        subscribeRooms(listener, onDenied) {
            const stopRooms = socket.subscribe({
                destination: '/user/queue/chat-room-updates', workspaceId: scope.workspaceId,
                message: body => listener(body as ChatRoomEvent),
                ready: () => { summaries = true; connected(); },
                rejected: () => { denied(); onDenied?.(); }, disconnected: disconnect
            });
            const stopResults = socket.subscribe({
                destination: '/user/queue/chat-message-results',
                message: body => {
                    const result = body as Result;
                    if (result.success && (result.data?.projectId !== result.projectId
                        || result.data.clientMessageId !== result.clientMessageId
                        || result.data.senderUserId !== scope.userId)) return;
                    pending.get(result.projectId + ':' + result.clientMessageId)?.(result);
                },
                ready: () => { results = true; connected(); },
                rejected: socket.reconnect
            });
            return () => {
                stopRooms();
                stopResults();
                notify = undefined;
                disconnect();
            };
        },
        subscribeMessages(id, listener) {
            let resolve!: (allowed: boolean) => void;
            const ready = new Promise<boolean>(done => { resolve = done; });
            rooms.set(id, ready);
            const stop = socket.subscribe({
                destination: '/topic/projects/' + id,
                message: body => listener(body as ChatMessage),
                ready: () => resolve(true),
                rejected: () => resolve(false)
            });
            return () => {
                rooms.delete(id);
                resolve(false);
                stop();
                for (const [key, finish] of pending) if (key.startsWith(id + ':')) finish(uncertain);
            };
        },
        send(id, request) {
            const key = id + ':' + request.clientMessageId;
            if (!results || !summaries || pending.has(key)) return Promise.resolve(uncertain);
            return new Promise(resolve => {
                const timer = setTimeout(() => finish(uncertain), 10000);
                const finish = (response: ApiResponse<ChatMessage>) => {
                    clearTimeout(timer);
                    pending.delete(key);
                    resolve(response);
                };
                pending.set(key, finish);
                try {
                    if (!socket.send(id, JSON.stringify(request))) finish(uncertain);
                } catch {
                    finish(uncertain);
                }
            });
        },
        reconnect: socket.reconnect
    };
}
