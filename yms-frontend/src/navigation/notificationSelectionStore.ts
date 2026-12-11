export type NotificationSelectionFeedback = {
    message?: string;
    retryNotificationId?: number;
};

export type NotificationSelectionSnapshot = {
    pendingNotificationId: number | null;
    feedback: NotificationSelectionFeedback | undefined;
};

export type NotificationSelectionOwner = symbol;

export type NotificationSelectionIntent = {
    readonly owner: NotificationSelectionOwner;
    readonly notificationId: number;
};

const EMPTY_SNAPSHOT: NotificationSelectionSnapshot = {
    pendingNotificationId: null,
    feedback: undefined
};

const listeners = new Set<() => void>();
let snapshot = EMPTY_SNAPSHOT;
let activeIntent: NotificationSelectionIntent | null = null;
let visibleOwner: NotificationSelectionOwner | null = null;

/** 한 알림 진입점의 요청과 안내를 다른 hook 인스턴스와 구분할 소유 토큰을 만듭니다. */
export function createNotificationSelectionOwner(): NotificationSelectionOwner {
    return Symbol('notification-selection-owner');
}

/** 현재 공유 선택 상태를 반환하며 useSyncExternalStore 구독 사이에는 같은 객체를 유지합니다. */
export function getNotificationSelectionSnapshot(): NotificationSelectionSnapshot {
    return snapshot;
}

/** 공유 선택 상태 변경을 구독하고 해제 함수를 반환합니다. */
export function subscribeNotificationSelection(listener: () => void): () => void {
    listeners.add(listener);
    return () => listeners.delete(listener);
}

/**
 * 최신 알림 선택을 시작하고 이전 요청과 안내를 대체합니다.
 * 같은 알림이 이미 진행 중이면 중복 요청을 만들지 않고 null을 반환합니다.
 */
export function beginNotificationSelection(
    owner: NotificationSelectionOwner,
    notificationId: number
): NotificationSelectionIntent | null {
    if (activeIntent?.notificationId === notificationId) return null;

    const intent: NotificationSelectionIntent = {
        owner,
        notificationId
    };
    activeIntent = intent;
    visibleOwner = owner;
    publish({
        pendingNotificationId: notificationId,
        feedback: undefined
    });
    return intent;
}

/** 비동기 단계가 현재 탭에서 가장 최근에 시작한 알림 선택인지 확인합니다. */
export function isNotificationSelectionCurrent(
    intent: NotificationSelectionIntent
): boolean {
    return activeIntent === intent;
}

/** 현재 요청의 안내만 공유하고 복구 가능한 실패에만 재시도할 알림 ID를 남깁니다. */
export function reportNotificationSelection(
    intent: NotificationSelectionIntent,
    message: string,
    retryable: boolean
): void {
    if (!isNotificationSelectionCurrent(intent)) return;

    publish({
        pendingNotificationId: intent.notificationId,
        feedback: {
            message,
            retryNotificationId: retryable ? intent.notificationId : undefined
        }
    });
}

/** 현재 요청을 완료하고 오류 안내가 없으면 공유 상태를 초기화합니다. */
export function finishNotificationSelection(intent: NotificationSelectionIntent): void {
    if (!isNotificationSelectionCurrent(intent)) return;

    activeIntent = null;
    if (snapshot.feedback?.message) {
        publish({ ...snapshot, pendingNotificationId: null });
        return;
    }

    visibleOwner = null;
    publish(EMPTY_SNAPSHOT);
}

/**
 * 지정한 진입점이 소유한 진행 요청과 안내만 취소합니다.
 * 다른 Drawer 또는 Dashboard hook이 소유한 최신 선택에는 영향을 주지 않습니다.
 */
export function cancelNotificationSelection(owner: NotificationSelectionOwner): void {
    if (activeIntent?.owner === owner) activeIntent = null;
    if (visibleOwner !== owner) return;

    visibleOwner = null;
    publish(EMPTY_SNAPSHOT);
}

/** 새 snapshot을 모든 구독자에게 같은 순서로 알립니다. */
function publish(nextSnapshot: NotificationSelectionSnapshot): void {
    snapshot = nextSnapshot;
    listeners.forEach(listener => listener());
}
