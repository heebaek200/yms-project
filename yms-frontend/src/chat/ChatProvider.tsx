import { useEffect, useMemo, type ReactNode } from 'react';
import { createChatAdapter } from '../api/chat/realtimeChat';
import { RealtimeConnection } from '../realtime/connection';
import { useAuth } from '../contexts/AuthContext';
import { useWorkspace } from '../hooks/useWorkspace';
import { ChatContext, RealtimeContext } from './chatContext';
import { ChatSession } from './chatSession';

/** 사용자·제작팀 선택마다 새로운 세션을 열어 이전 응답을 분리합니다. */
export default function ChatProvider({ children }: { children: ReactNode }) {
    const { user } = useAuth();
    const { currentWorkspace, selectionRevision } = useWorkspace();
    const userId = user?.userId;
    const workspaceId = currentWorkspace?.workspaceId;
    const context = user && !user.policyConsentRequired && !user.profileSetupRequired ? user.sessionContext : null;
    const socket = useMemo(() => context ? new RealtimeConnection(context) : null, [context]);
    useEffect(() => {
        socket?.start();
        return () => socket?.stop();
    }, [socket]);
    const session = useMemo(() => {
        if (!socket || userId === undefined || workspaceId === undefined) return null;
        const scope = { userId, workspaceId, selectionRevision };
        return new ChatSession(scope, createChatAdapter(scope, socket));
    }, [userId, workspaceId, selectionRevision, socket]);
    useEffect(() => {
        if (!session) return;
        session.start();
        return () => session.stop();
    }, [session]);
    return <RealtimeContext value={socket}>
        <ChatContext value={session}>{children}</ChatContext>
    </RealtimeContext>;
}
