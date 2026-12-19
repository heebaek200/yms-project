import type { ApiResponse } from '../api/types';

export type ChatScope = { workspaceId: number; userId: number; selectionRevision?: number };
export type ChatConnectionStatus = 'connecting' | 'connected' | 'disconnected';

/** 메시지 ID와 별도로 같은 방의 선행 확정 메시지를 식별합니다. */
export type ChatMessage = {
    chatMessageId: number;
    previousMessageId: number | null;
    projectId: number;
    clientMessageId: string;
    senderProjectMemberId: number;
    senderUserId: number;
    senderName: string;
    message: string;
    sentAt: string;
};

export type ChatReadState = {
    lastMessageId: number | null;
    lastReadMessageId: number | null;
    unreadCount: number;
};

export type ChatRoom = ChatReadState & {
    projectId: number;
    projectTitle: string;
    archived: boolean;
    lastMessage: string | null;
    lastSenderName: string | null;
    lastMessageAt: string | null;
};

export type ChatRoomPage = {
    items: ChatRoom[];
    page: number;
    size: number;
    totalCount: number;
};

export type ChatMessagePage = {
    messages: ChatMessage[];
    nextBeforeMessageId: number | null;
    hasMore: boolean;
};

type RoomEventBase = { workspaceId: number; projectId: number };
export type ChatRoomEvent = RoomEventBase & (
    | { type: 'ROOM_UPDATED'; room: ChatRoom }
    | { type: 'ROOM_STATE_CHANGED' | 'ROOM_REMOVED' }
);

export type ChatSendRequest = { clientMessageId: string; message: string };

/** 화면과 상태 계층이 공유하는 REST/실시간 전송 경계입니다. */
export interface ChatAdapter {
    listRooms(query?: { keyword?: string; page?: number; size?: number }): Promise<ApiResponse<ChatRoomPage>>;
    getRoom(projectId: number): Promise<ApiResponse<ChatRoom>>;
    getMessages(projectId: number, query?: { beforeMessageId?: number; size?: number }): Promise<ApiResponse<ChatMessagePage>>;
    markRead(projectId: number, lastReadMessageId: number): Promise<ApiResponse<ChatReadState>>;
    send(projectId: number, request: ChatSendRequest): Promise<ApiResponse<ChatMessage>>;
    subscribeRooms(listener: (event: ChatRoomEvent) => void, denied?: () => void): () => void;
    subscribeMessages(projectId: number, listener: (message: ChatMessage) => void): () => void;
    subscribeConnection(listener: (status: ChatConnectionStatus) => void): () => void;
    reconnect(): void;
}
