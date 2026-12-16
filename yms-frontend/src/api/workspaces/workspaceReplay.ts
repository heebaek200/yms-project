import { holdMockTabLock } from './workspaceMutationQueue';

/**
 * 열린 탭의 식별자만 Web Locks에 등록합니다. 탭을 닫으면 브라우저가 해제하므로
 * 마지막 탭 종료 후 Mock이 초기화돼도 이전 세션의 권한이나 대기 상태가 남지 않습니다.
 */
const PRESENCE_PREFIX = 'yms-mock-workspace-tab-';
// 개발 모드의 재구독이나 사용자 변경 때도 같은 문서가 이전 구독의 응답을 기다리지 않습니다.
const tabId = crypto.getRandomValues(new Uint32Array(4)).join('-');
const pending = new Map<number, () => Promise<void>>();

/** 초기 권한 복구 중에는 기본 데이터의 OWNER 권한으로 조회·저장하지 않습니다. */
export function isRestoringMembership(userId: number) {
    return pending.has(userId);
}

/** 제작팀 선택과 직접 링크 진입 전에 기존 탭들의 복구 결과를 확인합니다. */
export async function waitForMembershipReplay(userId: number) {
    while (pending.has(userId)) await pending.get(userId)?.();
}

/** 첫 요청 시점에 존재한 탭만 기다리고, 응답하지 않는 탭이 계속 열려 있으면 목록 재시도를 안내합니다. */
export function trackMembershipReplay(userId: number, requestReplay: () => void) {
    const locks = window.navigator?.locks;
    if (!locks?.query) return;
    const ownName = PRESENCE_PREFIX + tabId;
    const readPeers = async () => new Set((await locks.query()).held
        ?.flatMap(({ name }) => name?.startsWith(PRESENCE_PREFIX) && name !== ownName ? [name] : []));
    let round = startReplay(userId, readPeers, requestReplay);
    const release = holdMockTabLock(locks, ownName);
    return {
        tabId,
        restart() {
            round.close();
            round = startReplay(userId, readPeers, requestReplay);
        },
        confirm(peerId: string) { round.confirm(peerId); },
        close() {
            round.close();
            release();
        }
    };
}

/** 최초 진입과 재가입은 각각 해당 시점에 열려 있는 탭의 응답을 기다립니다. */
function startReplay(userId: number, readPeers: () => Promise<Set<string>>, requestReplay: () => void) {
    const initial = readPeers();
    const received = new Set<string>();
    let finish: () => void;
    const ready = new Promise<void>(resolve => { finish = resolve; });
    const check = async () => {
        const peers = await initial;
        if ([...peers].every(name => received.has(name))) {
            if (pending.get(userId) === wait) pending.delete(userId);
            finish();
        }
    };
    let retry = false;
    const wait = async () => {
        if (retry) requestReplay();
        let timeout: ReturnType<typeof setTimeout> | undefined;
        const deadline = new Promise<void>(resolve => { timeout = setTimeout(resolve, 3000); });
        await Promise.race([ready, deadline]);
        clearTimeout(timeout);
        if (pending.get(userId) !== wait) return;
        // 대기 중 닫힌 탭은 더 이상 응답할 수 없습니다.
        const open = await readPeers();
        for (const name of await initial) if (!open.has(name)) received.add(name);
        await check();
        if (pending.get(userId) === wait) {
            retry = true;
            throw new Error('다른 탭의 제작팀 권한을 확인하지 못했습니다.');
        }
    };
    pending.set(userId, wait);
    void check();
    return {
        confirm(peerId: string) {
            received.add(PRESENCE_PREFIX + peerId);
            void check();
        },
        close() {
            if (pending.get(userId) === wait) pending.delete(userId);
            finish();
        }
    };
}
