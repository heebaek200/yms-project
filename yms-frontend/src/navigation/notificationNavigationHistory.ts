import { readAnalyticsWorkspaceSwitchQuery } from '../routes/analyticsQuery';
import { getWorkspaceSwitchDestination } from '../routes/navigation';

const HISTORY_WORKSPACE_ID = 'notificationWorkspaceId';
const FOCUS_FROM_NOTIFICATION = 'focusFromNotification';
let notificationPushPending = false;
let notificationPushGeneration = 0;

type StateRecord = Record<string, unknown>;

export type NotificationNavigationState = StateRecord & {
    focusFromNotification: true;
    notificationWorkspaceId: number;
};

export type NotificationHistoryDestination = {
    pathname: string;
    search: string;
};

/** 알림 이동 state에 목적지 포커스와 해당 이력 항목의 Workspace 소속을 기록합니다. */
export function createNotificationNavigationState(
    workspaceId: number,
    existingState?: unknown
): NotificationNavigationState {
    return {
        ...asStateRecord(existingState),
        [FOCUS_FROM_NOTIFICATION]: true,
        [HISTORY_WORKSPACE_ID]: workspaceId
    } as NotificationNavigationState;
}

/** 현재 history 항목이 생성된 Workspace를 알림 이동 state에서 읽습니다. */
export function readNotificationHistoryWorkspaceId(state: unknown): number | null {
    const value = asStateRecord(state)[HISTORY_WORKSPACE_ID];
    return typeof value === 'number' && Number.isInteger(value) && value > 0
        ? value
        : null;
}

/** 알림 목적지가 포커스를 요청한 이력 항목인지 판별합니다. */
export function shouldFocusNotificationTarget(state: unknown): boolean {
    return asStateRecord(state)[FOCUS_FROM_NOTIFICATION] === true;
}

/** 일반 화면의 이력도 등록해 여러 항목을 뒤로 이동할 때 제작팀 소속을 확인할 수 있게 합니다. */
export function rememberNotificationHistoryWorkspace(workspaceId: number): void {
    if (typeof window === 'undefined') return;
    const current = asStateRecord(window.history.state);
    if (readNotificationHistoryWorkspaceId(current.usr) === null) {
        writeHistoryWorkspace(current, workspaceId);
    }
}

/**
 * 교차 Workspace 알림 이동 직전 현재 history 항목에 원래 Workspace를 보존합니다.
 * React Router의 내부 key/index를 유지하고 사용자 state만 확장하여 Back 시 소속을 판별합니다.
 * 반환한 cleanup은 목적지 PUSH 완료 또는 실패 직후 호출해 POP 정규화 배제를 종료해야 합니다.
 */
export function markNotificationNavigationSource(workspaceId: number): () => void {
    if (typeof window === 'undefined') return () => {};

    const current = asStateRecord(window.history.state);
    writeHistoryWorkspace(current, workspaceId);

    // selectWorkspace와 목적지 PUSH 사이의 Render가 출발 항목을 POP 복원으로 오인하지 않게 합니다.
    const generation = ++notificationPushGeneration;
    notificationPushPending = true;

    // 더 최신 알림 이동이 시작된 경우 이전 cleanup이 새 이동의 가드를 해제하지 않습니다.
    return () => {
        if (generation === notificationPushGeneration) {
            notificationPushPending = false;
        }
    };
}

/** 교차 Workspace 알림이 같은 실행 흐름에서 목적지 PUSH를 준비 중인지 반환합니다. */
export function isNotificationPushPending(): boolean {
    return notificationPushPending;
}

/** 제작팀 전환과 다른 팀의 이력 복귀 시 프로젝트 목록에 공통으로 적용할 조건만 남깁니다. */
export function readProjectWorkspaceSwitchQuery(params: URLSearchParams): URLSearchParams {
    return retainQuery(params, ['view', 'status', 'participation', 'keyword']);
}

/**
 * 교차 Workspace 이력 복원 시 기존 WorkspaceSwitcher와 같은 Route·Query 정리 정책을 적용합니다.
 * Project 등 상세 Route는 목록으로, 정산은 공통 필터만, Messenger·재무는 목록 기본값으로 돌립니다.
 */
export function getNotificationHistoryDestination(
    pathname: string,
    search: string
): NotificationHistoryDestination {
    const destination = getWorkspaceSwitchDestination(pathname);
    const current = new URLSearchParams(search);

    if (destination === '/analytics') {
        return {
            pathname: destination,
            search: readAnalyticsWorkspaceSwitchQuery(current).toString()
        };
    }

    if (destination === '/workspace/settlements' || destination === '/my/settlements') {
        current.delete('workerMemberId');
        current.delete('page');
        current.delete('settlementId');
        return { pathname: destination, search: current.toString() };
    }

    if (destination === '/projects' && pathname === '/projects') {
        return {
            pathname: destination,
            search: readProjectWorkspaceSwitchQuery(current).toString()
        };
    }

    if (destination === '/project-groups' && pathname === '/project-groups') {
        return {
            pathname: destination,
            search: retainQuery(current, ['keyword', 'status', 'startDate', 'endDate']).toString()
        };
    }

    if (destination !== pathname || destination === '/messenger' || destination === '/finance') {
        return { pathname: destination, search: '' };
    }

    return { pathname: destination, search: current.toString() };
}

/** 정리된 이력 항목을 현재 Workspace 소속으로 갱신하고 이전 목적지 포커스 요청을 제거합니다. */
export function replaceNotificationHistoryState(
    state: unknown,
    workspaceId: number
): StateRecord {
    const next: StateRecord = {
        ...asStateRecord(state),
        [HISTORY_WORKSPACE_ID]: workspaceId
    };
    delete next[FOCUS_FROM_NOTIFICATION];
    return next;
}

/**
 * URL이 이미 안전한 POP 항목은 Router 내비게이션 없이 현재 Workspace 소속으로 다시 표시합니다.
 * Router의 key/index와 다른 사용자 state를 유지하고 이전 알림 목적지 포커스만 제거합니다.
 */
export function replaceNotificationHistoryWorkspace(workspaceId: number): void {
    if (typeof window === 'undefined') return;
    const current = asStateRecord(window.history.state);
    window.history.replaceState({
        ...current,
        usr: replaceNotificationHistoryState(current.usr, workspaceId)
    }, '');
}

/** 이식 가능한 Query만 원래 순서로 복사합니다. */
function retainQuery(params: URLSearchParams, allowed: readonly string[]): URLSearchParams {
    const next = new URLSearchParams();
    params.forEach((value, key) => {
        if (allowed.includes(key)) next.append(key, value);
    });
    return next;
}

/** Router가 관리하는 key와 index를 유지하며 현재 항목의 사용자 상태만 갱신합니다. */
function writeHistoryWorkspace(current: StateRecord, workspaceId: number): void {
    window.history.replaceState({
        ...current,
        usr: { ...asStateRecord(current.usr), [HISTORY_WORKSPACE_ID]: workspaceId }
    }, '');
}

function asStateRecord(value: unknown): StateRecord {
    return typeof value === 'object' && value !== null
        ? value as StateRecord
        : {};
}
