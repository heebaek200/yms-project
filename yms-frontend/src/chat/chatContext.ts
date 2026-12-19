import { createContext, useContext, useSyncExternalStore } from 'react';
import type { RealtimeConnection } from '../realtime/connection';
import type { ChatSession } from './chatSession';

export const RealtimeContext = createContext<RealtimeConnection | null>(null);
export const ChatContext = createContext<ChatSession | null>(null);

/** 프로젝트 상세와 메신저가 공유할 현재 채팅 세션입니다. */
export function useChatSession() {
    return useContext(ChatContext);
}

/** 특정 방의 상태만 읽어 다른 방의 갱신에서 다시 그리지 않습니다. */
export function useChatRoom(session: ChatSession, projectId: number) {
    return useSyncExternalStore(session.subscribe, () => session.getRoom(projectId));
}
