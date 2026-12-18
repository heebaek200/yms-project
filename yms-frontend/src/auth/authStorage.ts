import type { AuthUser, AuthSession } from '../types/auth';

export type Session = AuthSession;

type Snapshot = {
    session: Session | null;
    phase: 'loading' | 'ready' | 'error';
    message?: string;
};

let snapshot: Snapshot = { session: null, phase: 'loading' };
const listeners = new Set<() => void>();

/** React와 요청 인터셉터가 같은 탭 메모리를 읽는다. */
export const current = () => snapshot;
export function subscribe(listener: () => void) {
    listeners.add(listener);
    return () => { listeners.delete(listener); };
}

/** 토큰은 새로고침과 함께 폐기하고 브라우저 저장소에 쓰지 않는다. */
export function publish(session: Session | null, phase: Snapshot['phase'] = 'ready', message?: string) {
    if (snapshot.session && snapshot.session.sessionContext !== session?.sessionContext && phase !== 'error') {
        try {
            sessionStorage.removeItem('yms-current-workspace:' + snapshot.session.userId);
        } catch {
            // 저장소 접근이 차단되어도 이전 토큰과 화면 상태를 폐기한다.
        }
    }
    snapshot = { session, phase, message };
    listeners.forEach(listener => listener());
}

/** 업무 Mock이 사용하는 사용자와 토큰을 현재 탭에서만 제공한다. */
export function loadStoredAuth() {
    const session = snapshot.session;
    if (!session) return null;
    const { userId, name, email, roles, profileSetupRequired, accessToken, tokenType } = session;
    return { user: { userId, name, email, roles, profileSetupRequired }, accessToken, tokenType };
}

/** 같은 세션에서 저장한 프로필만 반영한다. */
export function updateUser(data: Partial<AuthUser>, context: string) {
    const session = snapshot.session;
    if (session?.sessionContext === context) publish({ ...session, ...data });
}
