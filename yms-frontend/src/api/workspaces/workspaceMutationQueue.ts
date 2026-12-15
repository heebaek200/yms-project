const workspaceMutationTails = new Map<number, Promise<void>>();

/** 잠금 이름으로 열린 탭의 상태만 표시합니다. 반환한 함수 호출 또는 탭 종료 시 브라우저가 해제합니다. */
export function holdMockTabLock(locks: LockManager, name: string) {
    let release!: () => void;
    const lifetime = new Promise<void>(resolve => { release = resolve; });
    void locks.request(name, () => lifetime);
    return release;
}

/**
 * 같은 Workspace의 멤버와 프로젝트 변경은 탭 간에도 순서대로 실행합니다.
 * 콜백 성공·실패와 관계없이 다음 요청을 해제하고 반환값 또는 오류를 호출자에게 전달합니다.
 * @param delayMs 브라우저에서는 잠금 획득 뒤 Mock 응답을 기다려 앞선 탭의 storage 알림을 먼저 처리합니다.
 */
export async function withWorkspaceMutation<T>(
    workspaceId: number,
    delayMs: number,
    mutation: () => T | Promise<T>
): Promise<T> {
    const wait = () => new Promise<void>(resolve => setTimeout(resolve, delayMs));
    if (typeof window !== 'undefined' && window.navigator?.locks) {
        return window.navigator.locks.request(`yms-mock-membership-${workspaceId}`, async () => {
            await wait();
            return mutation();
        });
    }

    // Web Locks를 지원하지 않는 환경에서는 기존 탭 내부 큐를 사용합니다.
    await wait();
    const previousTail = workspaceMutationTails.get(workspaceId) ?? Promise.resolve();
    let releaseCurrent: () => void = () => undefined;
    const currentTail = new Promise<void>(resolve => {
        releaseCurrent = resolve;
    });

    // 후속 요청은 현재 요청이 명시적으로 해제될 때까지 같은 Workspace에서 대기합니다.
    const queuedTail = previousTail.then(() => currentTail);
    workspaceMutationTails.set(workspaceId, queuedTail);
    await previousTail;

    try {
        return await mutation();
    } finally {
        releaseCurrent();
        if (workspaceMutationTails.get(workspaceId) === queuedTail) {
            workspaceMutationTails.delete(workspaceId);
        }
    }
}
