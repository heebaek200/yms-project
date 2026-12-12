import { useCallback, useLayoutEffect, useRef, useSyncExternalStore } from 'react';
import { useLocation, useNavigate, useNavigation } from 'react-router';
import type { NotificationItem } from '../api/notifications/notifications';
import { resolveNotificationDestination } from '../api/notifications/notificationTargets';
import { useAuth } from '../contexts/AuthContext';
import { createNotificationNavigationState, markNotificationNavigationSource } from '../navigation/notificationNavigationHistory';
import {
    beginNotificationSelection,
    cancelNotificationSelection,
    createNotificationSelectionOwner,
    finishNotificationSelection,
    getNotificationSelectionSnapshot,
    isNotificationSelectionCurrent,
    reportNotificationSelection,
    subscribeNotificationSelection,
    type NotificationSelectionOwner
} from '../navigation/notificationSelectionStore';
import { selectNotification } from '../navigation/selectNotification';
import { confirmUnsavedChanges, navigateAfterConfirmation } from '../navigation/unsavedChangesGuard';
import { useNotifications } from './useNotifications';
import { useWorkspace } from './useWorkspace';

/** 현재 계정, 제작팀과 화면에 속하는 알림 선택을 시작하고 취소합니다. */
export function useNotificationNavigation() {
    const { user } = useAuth();
    const { currentWorkspace, selectWorkspace } = useWorkspace();
    const { readNotification, isReadingAll, updatingNotificationIds } = useNotifications();
    const navigate = useNavigate();
    const location = useLocation();
    const navigation = useNavigation();
    const ownerRef = useRef<NotificationSelectionOwner | null>(null);
    if (ownerRef.current === null) {
        ownerRef.current = createNotificationSelectionOwner();
    }
    const owner = ownerRef.current;
    const selection = useSyncExternalStore(
        subscribeNotificationSelection,
        getNotificationSelectionSnapshot,
        getNotificationSelectionSnapshot
    );

    const cancel = useCallback(() => {
        cancelNotificationSelection(owner);
    }, [owner]);

    // 계정·제작팀·경로 변경이나 소유 진입점 unmount는 해당 요청만 취소합니다.
    useLayoutEffect(() => {
        return () => cancelNotificationSelection(owner);
    }, [
        currentWorkspace?.myRole,
        currentWorkspace?.workspaceId,
        location.key,
        navigation.location?.key,
        owner,
        user?.email,
        user?.userId
    ]);

    async function open(notification: NotificationItem) {
        const { notificationId } = notification;
        if (!user || navigation.location || isReadingAll
            || updatingNotificationIds.has(notificationId)) return false;

        const intent = beginNotificationSelection(owner, notificationId);
        if (!intent) return false;
        const isCurrent = () => isNotificationSelectionCurrent(intent);
        const report = (message: string, retryable: boolean) => {
            reportNotificationSelection(intent, message, retryable);
        };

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
                            report('이 제작팀에 접근할 수 없습니다.', true);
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
            finishNotificationSelection(intent);
        }
    }

    return {
        open,
        cancel,
        feedback: selection.feedback,
        ownsSelection: selection.owner === owner,
        pendingNotificationId: selection.pendingNotificationId
    };
}
