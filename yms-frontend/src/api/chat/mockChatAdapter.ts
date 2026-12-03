import type { ApiFailureResponse, ApiResponse } from '../types';
import {
    getProjectMemberId, readProject, readProjectMemberMeta, readProjects, subscribeProjectChanges
} from '../projects/projectStore';
import { findActiveWorkspaceMemberByUserId } from '../workspaces/members';
import type { ProjectDetail } from '../../types/project';
import type {
    ChatAdapter, ChatConnectionStatus, ChatMessage, ChatRoom, ChatRoomEvent, ChatScope, ChatSendRequest
} from '../../chat/chatAdapter';

type Operation = 'list' | 'room' | 'messages' | 'read' | 'send' | 'send-result';
type Subscriptions = {
    scope: ChatScope;
    rooms: Set<(event: ChatRoomEvent) => void>;
    messages: Map<number, Set<(message: ChatMessage) => void>>;
    connection: Set<(status: ChatConnectionStatus) => void>;
};

const subscribers = new Set<Subscriptions>();
const messagesByProject = new Map<number, ChatMessage[]>();
const readPositions = new Map<number, number | null>();
const sentMessages = new Map<string, ChatMessage>();
const failures = new Set<Operation>();
const UUID = /^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/i;
let nextId = 5000;
const connections = new Map<string, { status: ChatConnectionStatus; attempt: number }>();

/** 한 탭에서도 테스트 사용자별 전송 연결을 분리합니다. */
function connectionFor(scope: ChatScope) {
    const key = `${scope.workspaceId}:${scope.userId}`;
    let connection = connections.get(key);
    if (!connection) {
        connection = { status: 'connected', attempt: 0 };
        connections.set(key, connection);
    }
    return connection;
}

/** 서버의 공통 Mock 오류 응답을 구성합니다. */
function fail(errorCode: string, message: string): ApiFailureResponse {
    return { success: false, errorCode, message, errors: null };
}

/** 저장 및 조회 시 실제 Workspace·Project 참여 상태를 확인합니다. */
function membership(scope: ChatScope, projectId: number) {
    const project = readProject(scope.workspaceId, projectId);
    const workspaceMember = findActiveWorkspaceMemberByUserId(scope.workspaceId, scope.userId);
    const member = project?.members.find(item => item.active && item.workspaceMemberId === workspaceMember?.workspaceMemberId);
    if (!project || !member || (member.permission !== 'EDIT' && member.permission !== 'VIEW')) return null;
    return { project, member, memberId: getProjectMemberId(projectId, member.workspaceMemberId) };
}

/** 테스트 데이터와 실시간 전송이 동일한 확정 메시지 순서를 사용합니다. */
function appendMessage(projectId: number, member: ProjectDetail['members'][number], message: string, sentAt: string, clientMessageId: string): ChatMessage {
    const messages = messagesByProject.get(projectId) ?? [];
    const created = {
        chatMessageId: nextId++,
        previousMessageId: messages.at(-1)?.chatMessageId ?? null,
        projectId,
        clientMessageId,
        senderProjectMemberId: getProjectMemberId(projectId, member.workspaceMemberId),
        senderUserId: member.userId,
        senderName: member.name,
        message,
        sentAt
    };
    messages.push(created);
    messagesByProject.set(projectId, messages);
    return created;
}

/** 새 참여의 읽음 기준을 참여 저장과 같은 동기 작업에서 초기화합니다. */
function initializeReads(project: ProjectDetail, before?: ProjectDetail | null) {
    for (const member of project.members) {
        const id = getProjectMemberId(project.projectId, member.workspaceMemberId);
        if (readPositions.has(id) || (!member.active && before !== undefined)) continue;
        const messages = messagesByProject.get(project.projectId) ?? [];
        const joinedAt = readProjectMemberMeta(project.projectId, member.workspaceMemberId)?.joinedAt;
        const previous = before === undefined
            ? messages.findLast(message => joinedAt && Date.parse(message.sentAt) < Date.parse(joinedAt))
            : messages.at(-1);
        readPositions.set(id, previous?.chatMessageId ?? null);
    }
}

const camera = readProject(1, 11);
if (camera) {
    const replies = ['이번 편 일정 확인했습니다.', '편집본을 확인하고 의견 남길게요.', '수정할 구간을 작업에 정리했어요.'];
    for (let index = 0; index < 52; index += 1) {
        const clientMessageId = `00000000-0000-4000-8000-${String(index).padStart(12, '0')}`;
        appendMessage(11, camera.members[index % 2], replies[index % replies.length], new Date(Date.UTC(2026, 9, 2, 3, index)).toISOString(), clientMessageId);
    }
}
const sample = readProject(2, 32);
const sampleOwner = sample?.members.find(member => member.isOwner);
if (sampleOwner) {
    appendMessage(32, sampleOwner, '쇼츠 마감본을 확인해 주세요.', '2026-10-03T12:10:00+09:00', '00000000-0000-4000-8000-000000000052');
}
readProjects().forEach(project => initializeReads(project));

/** 읽음 위치와 미읽음 수를 같은 저장소 시점에서 계산합니다. */
function summarize(project: ProjectDetail, memberId: number): ChatRoom {
    const messages = messagesByProject.get(project.projectId) ?? [];
    const last = messages.at(-1);
    const cursor = readPositions.get(memberId) ?? null;
    return {
        projectId: project.projectId, projectTitle: project.title, archived: project.archivedAt !== null,
        lastMessage: last?.message ?? null, lastMessageId: last?.chatMessageId ?? null,
        lastSenderName: last?.senderName ?? null, lastMessageAt: last?.sentAt ?? null,
        lastReadMessageId: cursor,
        unreadCount: messages.filter(message => message.chatMessageId > (cursor ?? 0) && message.senderProjectMemberId !== memberId).length
    };
}

/** 커밋 후 이벤트를 전달하면서 대상 구독의 최신 권한을 확인합니다. */
function publishUpdate(workspaceId: number, projectId: number, message?: ChatMessage, readerId?: number) {
    queueMicrotask(() => {
        for (const sub of subscribers) {
            if (sub.scope.workspaceId !== workspaceId || (readerId !== undefined && readerId !== sub.scope.userId)) continue;
            if (connectionFor(sub.scope).status !== 'connected') continue;
            const access = membership(sub.scope, projectId);
            if (!access) continue;
            if (message) sub.messages.get(projectId)?.forEach(listener => listener(message));
            const event: ChatRoomEvent = { type: 'ROOM_UPDATED', workspaceId, projectId, room: summarize(access.project, access.memberId) };
            sub.rooms.forEach(listener => listener(event));
        }
    });
}

subscribeProjectChanges((before, after) => {
    const project = after ?? before;
    if (!project) return;
    if (after) initializeReads(after, before);
    for (const sub of subscribers) {
        if (sub.scope.workspaceId !== project.workspaceId) continue;
        const wasActive = Boolean(before?.members.some(member => member.userId === sub.scope.userId && member.active));
        const accessible = Boolean(membership(sub.scope, project.projectId));
        const type = wasActive && !accessible ? 'ROOM_REMOVED'
            : accessible && (!wasActive || before?.archivedAt !== after?.archivedAt || before?.title !== after?.title)
                ? 'ROOM_STATE_CHANGED' : null;
        if (!type) continue;
        // 이후 재참여하더라도 종료 이전에 예약된 본문은 다시 전달하지 않습니다.
        if (type === 'ROOM_REMOVED') sub.messages.delete(project.projectId);
        queueMicrotask(() => {
            if (connectionFor(sub.scope).status !== 'connected' || !subscribers.has(sub)) return;
            const event: ChatRoomEvent = { type, workspaceId: project.workspaceId, projectId: project.projectId };
            sub.rooms.forEach(listener => listener(event));
        });
    }
});

/** 실패를 주입할 수 있는 비동기 Mock 응답 경계입니다. */
async function request<T>(operation: Operation, work: () => ApiResponse<T>): Promise<ApiResponse<T>> {
    await new Promise(resolve => setTimeout(resolve, 100));
    if (failures.delete(operation)) return fail('CHAT_TEMPORARILY_UNAVAILABLE', '채팅 요청에 실패했습니다. 다시 시도해 주세요.');
    return work();
}

/** 인증 범위를 고정한 채팅 Mock 어댑터입니다. */
export function createMockChatAdapter(scope: ChatScope): ChatAdapter {
    const sub: Subscriptions = { scope, rooms: new Set(), messages: new Map(), connection: new Set() };
    const connection = connectionFor(scope);
    const forbidden = () => fail('FORBIDDEN_CHAT_ACCESS', '이 프로젝트의 채팅에 접근할 수 없습니다.');
    const subscribe = <T>(listeners: Set<T>, listener: T) => {
        subscribers.add(sub);
        listeners.add(listener);
        return () => {
            listeners.delete(listener);
            if (!sub.rooms.size && !sub.connection.size && ![...sub.messages.values()].some(items => items.size)) subscribers.delete(sub);
        };
    };

    return {
        listRooms: (query = {}) => request('list', () => {
            const keyword = query.keyword?.trim().toLowerCase() ?? '';
            const rooms = readProjects().flatMap(project => {
                if (project.workspaceId !== scope.workspaceId) return [];
                const access = membership(scope, project.projectId);
                return access ? [summarize(access.project, access.memberId)] : [];
            }).filter(room => [room.projectTitle, room.lastMessage].some(text => text?.toLowerCase().includes(keyword)));
            rooms.sort((left, right) => {
                if (left.lastMessageAt && right.lastMessageAt) {
                    return Date.parse(right.lastMessageAt) - Date.parse(left.lastMessageAt) || left.projectId - right.projectId;
                }
                return Number(Boolean(right.lastMessageAt)) - Number(Boolean(left.lastMessageAt)) || left.projectId - right.projectId;
            });
            const size = Number.isInteger(query.size) ? Math.max(1, Math.min(query.size!, 100)) : 20;
            const requestedPage = Number.isInteger(query.page) ? Math.max(1, query.page!) : 1;
            const page = Math.min(requestedPage, Math.max(1, Math.ceil(rooms.length / size)));
            return { success: true, data: { items: rooms.slice((page - 1) * size, page * size), page, size, totalCount: rooms.length } };
        }),
        getRoom: projectId => request('room', () => {
            const access = membership(scope, projectId);
            return access ? { success: true, data: summarize(access.project, access.memberId) } : forbidden();
        }),
        getMessages: (projectId, query = {}) => request('messages', () => {
            if (!membership(scope, projectId)) return forbidden();
            const size = Number.isInteger(query.size) ? Math.max(1, Math.min(query.size!, 100)) : 50;
            const eligible = (messagesByProject.get(projectId) ?? []).filter(message => message.chatMessageId < (query.beforeMessageId ?? Infinity));
            const messages = eligible.slice(-size);
            const hasMore = eligible.length > messages.length;
            return { success: true, data: { messages, hasMore, nextBeforeMessageId: hasMore ? messages[0].chatMessageId : null } };
        }),
        markRead: (projectId, id) => request('read', () => {
            const access = membership(scope, projectId);
            if (!access) return forbidden();
            if (!messagesByProject.get(projectId)?.some(message => message.chatMessageId === id)) return fail('INVALID_INPUT_VALUE', '이 방에 없는 메시지입니다.');
            const previous = readPositions.get(access.memberId) ?? 0;
            if (id > previous) {
                readPositions.set(access.memberId, id);
                publishUpdate(scope.workspaceId, projectId, undefined, scope.userId);
            }
            const { lastReadMessageId, lastMessageId, unreadCount } = summarize(access.project, access.memberId);
            return { success: true, data: { lastReadMessageId, lastMessageId, unreadCount } };
        }),
        send: (projectId, { clientMessageId, message }: ChatSendRequest) => request('send', () => {
            const access = membership(scope, projectId);
            if (!access) return forbidden();
            if (connection.status !== 'connected') return fail('CHAT_DISCONNECTED', '연결이 복구되면 다시 보내 주세요.');
            const body = message.trim();
            if (!body || body.length > 2000 || !UUID.test(clientMessageId)) return fail('INVALID_INPUT_VALUE', '메시지는 1자 이상 2,000자 이하로 입력해 주세요.');
            const key = `${access.memberId}:${clientMessageId.toLowerCase()}`;
            const previous = sentMessages.get(key);
            if (previous) return previous.message === body
                ? { success: true, data: previous }
                : fail('CHAT_MESSAGE_ID_CONFLICT', '같은 전송 ID로 다른 내용을 보낼 수 없습니다.');
            if (access.project.archivedAt) return fail('ARCHIVED_PROJECT_CHAT_SEND_FORBIDDEN', '보관을 해제한 뒤 메시지를 보낼 수 있습니다.');
            const created = appendMessage(projectId, access.member, body, new Date().toISOString(), clientMessageId.toLowerCase());
            sentMessages.set(key, created);
            publishUpdate(scope.workspaceId, projectId, created);
            if (failures.delete('send-result')) return fail('CHAT_TEMPORARILY_UNAVAILABLE', '전송 결과를 확인하지 못했습니다. 다시 보내 주세요.');
            return { success: true, data: created };
        }),
        subscribeRooms: listener => subscribe(sub.rooms, listener),
        subscribeMessages: (projectId, listener) => {
            const listeners = sub.messages.get(projectId) ?? new Set<(message: ChatMessage) => void>();
            if (membership(scope, projectId)) sub.messages.set(projectId, listeners);
            const unsubscribe = subscribe(listeners, listener);
            return () => {
                unsubscribe();
                if (!listeners.size && sub.messages.get(projectId) === listeners) sub.messages.delete(projectId);
            };
        },
        subscribeConnection: listener => {
            const unsubscribe = subscribe(sub.connection, listener);
            listener(connection.status);
            return unsubscribe;
        },
        reconnect: () => {
            const attempt = ++connection.attempt;
            publishConnection(scope, 'connecting');
            setTimeout(() => {
                if (attempt === connection.attempt) publishConnection(scope, 'connected');
            }, 250);
        }
    };
}

/** 같은 탭 검증에서 연결·개별 요청 실패를 제어합니다. */
export function setMockChatConnection(scope: ChatScope, connected: boolean) {
    connectionFor(scope).attempt += 1;
    publishConnection(scope, connected ? 'connected' : 'disconnected');
}

/** 연결 상태를 공유 어댑터 구독자에게 전달합니다. */
function publishConnection(scope: ChatScope, status: ChatConnectionStatus) {
    const connection = connectionFor(scope);
    connection.status = status;
    subscribers.forEach(sub => {
        if (connectionFor(sub.scope) === connection) sub.connection.forEach(listener => listener(status));
    });
}

/** 다음 단일 요청을 실패시켜 Mock 인수 조건을 재현합니다. */
export function failNextMockChatRequest(operation: Operation) {
    failures.add(operation);
}
