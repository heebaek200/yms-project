import { useEffect, useMemo, type ReactNode } from 'react';
import { createMockChatAdapter } from '../api/chat/mockChatAdapter';
import { useAuth } from '../contexts/AuthContext';
import { useWorkspace } from '../hooks/useWorkspace';
import { ChatContext } from './chatContext';
import { ChatSession } from './chatSession';

/** 사용자·제작팀 선택마다 새로운 세션을 열어 이전 응답을 분리합니다. */
export default function ChatProvider({ children }: { children: ReactNode }) {
    const { user } = useAuth();
    const { currentWorkspace } = useWorkspace();
    const userId = user?.userId;
    const workspaceId = currentWorkspace?.workspaceId;
    const session = useMemo(() => {
        if (userId === undefined || workspaceId === undefined) return null;
        const scope = { userId, workspaceId };
        return new ChatSession(scope, createMockChatAdapter(scope));
    }, [userId, workspaceId]);
    useEffect(() => {
        if (!session) return;
        session.start();
        return () => session.stop();
    }, [session]);
    return <ChatContext.Provider value={session}>{children}</ChatContext.Provider>;
}
