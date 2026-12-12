import type { NotificationItem } from '../api/notifications/notifications';
import type { NotificationDestination } from '../api/notifications/notificationTargets';

type ReadyDestination = Extract<NotificationDestination, { kind: 'ready' }>;

type NotificationSelection = {
    resolve: () => Promise<NotificationDestination>;
    isCurrent: () => boolean;
    confirmDeparture: () => boolean;
    read: (notificationId: number) => Promise<boolean>;
    open: (destination: ReadyDestination) => boolean;
    report: (message: string, retryable: boolean) => void;
};

/** 재시도는 현재 목록 원본에서 읽음 상태까지 갱신된 알림을 사용합니다. */
export function findNotificationForRetry(
    notifications: readonly NotificationItem[],
    notificationId?: number
) {
    return notifications.find(notification => notification.notificationId === notificationId);
}

/** 권한 확인과 읽음 처리를 거쳐 아직 유효한 알림 선택만 목적지를 엽니다. */
export async function selectNotification(notification: NotificationItem, selection: NotificationSelection) {
    const reportFailure = (message: string, retryable = true) => {
        if (selection.isCurrent()) selection.report(message, retryable);
        return false;
    };

    try {
        const destination = await selection.resolve();
        if (!selection.isCurrent()) return false;
        if (destination.kind === 'blocked') return reportFailure(destination.message);
        // 안내만 표시하는 알림은 화면을 떠나지 않으므로 미저장 확인이 필요 없습니다.
        if (destination.kind === 'ready' && !selection.confirmDeparture()) return false;
        if (!selection.isCurrent()) return false;
        if (!notification.read && !await selection.read(notification.notificationId)) {
            return reportFailure('알림을 읽음 처리하지 못했습니다. 다시 시도해 주세요.');
        }
        if (!selection.isCurrent()) return false;
        if (destination.kind === 'read-only') return reportFailure(destination.message, false);

        const latestDestination = await selection.resolve();
        if (!selection.isCurrent()) return false;
        if (latestDestination.kind !== 'ready') {
            return reportFailure(latestDestination.message, latestDestination.kind === 'blocked');
        }
        return selection.open(latestDestination);
    } catch {
        return reportFailure('알림 대상을 확인하지 못했습니다. 다시 시도해 주세요.');
    }
}
