import { useCallback, useLayoutEffect, useRef, useState } from 'react';
import { useLocation, useNavigate, useNavigation } from 'react-router';
import type { NotificationItem } from '../api/notifications/notifications';
import { resolveNotificationDestination } from '../api/notifications/notificationTargets';
import { useAuth } from '../contexts/AuthContext';
import { createNotificationNavigationState, markNotificationNavigationSource } from '../navigation/notificationNavigationHistory';
import { selectNotification } from '../navigation/selectNotification';
import { confirmUnsavedChanges, navigateAfterConfirmation } from '../navigation/unsavedChangesGuard';
import { useNotifications } from './useNotifications';
import { useWorkspace } from './useWorkspace';

type SelectionIntent = { notificationId: number; cancel: () => void };
type NavigationFeedback = { pending?: true; message?: string };

// 헤더와 대시보드에서 동시에 선택해도 한 탭에서 최신 선택만 후속 동작을 수행합니다.
let activeSelection: SelectionIntent | null = null;

/** 현재 계정, 제작팀과 화면에 속하는 알림 선택을 시작하고 취소합니다. */
export function useNotificationNavigation() {
    const { user } = useAuth();
    const { currentWorkspace, selectWorkspace } = useWorkspace();
    const { readNotification, isReadingAll, updatingNotificationIds } = useNotifications();
    const navigate = useNavigate();
    const location = useLocation();
    const navigation = useNavigation();
    const ownedSelection = useRef<SelectionIntent | null>(null);
    const [pendingNotificationId, setPendingNotificationId] = useState<number | null>(null);
    const [feedback, setFeedback] = useState<NavigationFeedback>();

    const cancel = useCallback(() => {
        if (activeSelection === ownedSelection.current) activeSelection = null;
        ownedSelection.current = null;
        setPendingNotificationId(null);
        setFeedback(undefined);
    }, []);

    useLayoutEffect(() => {
        setPendingNotificationId(null);
        setFeedback(undefined);
        return () => {
            if (activeSelection === ownedSelection.current) activeSelection = null;
            ownedSelection.current = null;
        };
    }, [user?.userId, user?.email, currentWorkspace?.workspaceId, currentWorkspace?.myRole, location.key, navigation.location?.key]);

    async function open(notification: NotificationItem) {
        const { notificationId } = notification;
        if (!user || navigation.location || isReadingAll || updatingNotificationIds.has(notificationId)
            || activeSelection?.notificationId === notificationId) return false;

        activeSelection?.cancel();
        const intent = { notificationId, cancel };
        activeSelection = intent;
        ownedSelection.current = intent;
        setPendingNotificationId(notificationId);
        setFeedback({ pending: true });
        const isCurrent = () => activeSelection === intent && ownedSelection.current === intent;
        const report = (message: string) => setFeedback({ message });

        try {
            return await selectNotification(notification, {
                isCurrent,
                resolve: () => resolveNotificationDestination(notification, user),
                confirmDeparture: () => confirmUnsavedChanges(true),
                read: readNotification,
                report,
                open: ({ path, workspaceId }) => {
                    let finishWorkspacePush: (() => void) | undefined;
                    if (workspaceId !== null && workspaceId !== currentWorkspace?.workspaceId) {
                        if (currentWorkspace) finishWorkspacePush = markNotificationNavigationSource(currentWorkspace.workspaceId);
                        if (!selectWorkspace(workspaceId)) {
                            finishWorkspacePush?.();
                            report('이 제작팀에 접근할 수 없습니다.');
                            return false;
                        }
                    }
                    const state = workspaceId === null
                        ? { focusFromNotification: true }
                        : createNotificationNavigationState(workspaceId);
                    try {
                        navigateAfterConfirmation(() => {
                            const movement = navigate(path, { state, flushSync: finishWorkspacePush !== undefined });
                            if (finishWorkspacePush) {
                                void Promise.resolve(movement).then(finishWorkspacePush, finishWorkspacePush);
                            }
                        });
                    } catch (error) {
                        finishWorkspacePush?.();
                        throw error;
                    }
                    return true;
                }
            });
        } finally {
            if (isCurrent()) {
                activeSelection = null;
                ownedSelection.current = null;
                setPendingNotificationId(null);
                setFeedback(current => current?.pending ? undefined : current);
            }
        }
    }

    return { open, cancel, feedback, pendingNotificationId };
}
