import { createContext } from 'react';

import type { NotificationItem } from '../api/notifications/notifications';
import type { InboxChange } from '../api/rest/notifications';

export type NotificationEvent = (Omit<NotificationItem, 'read' | 'chatUnreadCount'> & { success: true }) | InboxChange;
export type NotificationListeners = Set<(item: NotificationEvent) => void>;

export type NotificationReadAllError = {
    message: string;
    workspaceId?: number;
};

export type NotificationContextValue = {
    revision: number;
    listeners: NotificationListeners;
    unreadCount: number;
    updatingNotificationIds: ReadonlySet<number>;
    isReadingAll: boolean;
    readAllError: NotificationReadAllError | null;
    readNotification: (notificationId: number) => Promise<boolean>;
    readAllNotifications: (workspaceId?: number) => Promise<boolean>;
};

// Provider와 Hook을 분리하여 Fast Refresh가 컴포넌트만 안전하게 갱신되도록 합니다.
export const NotificationContext =
    createContext<NotificationContextValue | null>(null);
