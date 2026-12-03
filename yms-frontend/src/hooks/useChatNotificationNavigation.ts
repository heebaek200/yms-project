import { useLayoutEffect, useRef, useState } from 'react';
import { useLocation, useNavigate } from 'react-router';
import { createMockChatAdapter } from '../api/chat/mockChatAdapter';
import type { NotificationItem } from '../api/notifications/notifications';
import { useAuth } from '../contexts/AuthContext';
import { confirmUnsavedChanges, navigateAfterConfirmation } from '../navigation/unsavedChangesGuard';
import { useNotifications } from './useNotifications';
import { useWorkspace } from './useWorkspace';

// 두 알림 진입점 중 사용자가 마지막에 요청한 이동만 완료할 수 있습니다.
let latestIntent = 0;

/** 제작팀을 변경하기 전에 대상 채팅방을 검증하고 알림을 읽음 처리합니다. */
export function useChatNotificationNavigation() {
    const { user } = useAuth();
    const { workspaces, currentWorkspace, selectWorkspace } = useWorkspace();
    const { readNotification } = useNotifications();
    const navigate = useNavigate();
    const location = useLocation();
    const activeScope = useRef<symbol | null>(null);
    const [feedback, setFeedback] = useState<{ intent: number; pending?: true; message?: string }>();
    const cancel = () => { latestIntent += 1; setFeedback(undefined); };

    useLayoutEffect(() => {
        activeScope.current = Symbol();
        setFeedback(undefined);
        return () => { activeScope.current = null; };
    }, [user?.userId, currentWorkspace?.workspaceId, location.key]);

    async function open({ projectId, workspaceId, notificationId, read }: NotificationItem) {
        const intent = ++latestIntent;
        const scope = activeScope.current;
        const isCurrent = () => intent === latestIntent && scope === activeScope.current;
        const report = (message: string) => setFeedback({ intent, message });
        setFeedback({ intent, pending: true });
        if (!user || !workspaceId || !projectId || !workspaces.some(workspace => workspace.workspaceId === workspaceId)) {
            report('이 제작팀의 채팅방을 열 수 없습니다.');
            return false;
        }

        try {
            const result = await createMockChatAdapter({ workspaceId, userId: user.userId }).getRoom(projectId);
            if (!isCurrent()) return false;
            if (!result.success) {
                report(result.errorCode === 'FORBIDDEN_CHAT_ACCESS' ? '이 채팅방을 열 수 없습니다.' : result.message);
                return false;
            }
            if (!confirmUnsavedChanges(true)) {
                setFeedback(undefined);
                return false;
            }
            if (!read) {
                const succeeded = await readNotification(notificationId);
                if (!isCurrent()) return false;
                if (!succeeded) {
                    report('알림을 읽음 처리하지 못했습니다. 다시 시도해 주세요.');
                    return false;
                }
            }
            if (workspaceId !== currentWorkspace?.workspaceId && !selectWorkspace(workspaceId)) {
                report('이 제작팀의 채팅방을 열 수 없습니다.');
                return false;
            }
            setFeedback(undefined);
            navigateAfterConfirmation(() => void navigate(`/messenger?projectId=${projectId}`));
            return true;
        } catch {
            if (isCurrent()) report('채팅방을 열지 못했습니다. 다시 시도해 주세요.');
            return false;
        }
    }

    return { open, cancel, feedback: feedback?.intent === latestIntent ? feedback : undefined };
}
