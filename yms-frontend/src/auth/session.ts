import { current, publish, type Session } from './authStorage';

export const ONBOARDING = 'yms-onboarding-change';
export const REVISION = 'yms-auth-revision';
const SIGNED_OUT = 'yms-auth-signed-out';
const PENDING = 'yms-auth-pending';
const issuanceHeader = 'X-YMS-Session-Issuance';
const contextHeader = 'X-YMS-Session-Context';
const unsupported = '저장소와 Web Locks를 허용한 브라우저에서 HTTPS 또는 localhost로 열어 주세요.';
let revision = '';

/** 서버가 확정한 오류와 응답 유실을 구분한다. */
export class AuthFailure extends Error {
    code: string;
    retryAfter: number;
    constructor(code: string, message: string, retryAfter = 0) {
        super(message);
        this.code = code;
        this.retryAfter = retryAfter;
    }
}

/** 쿠키 변경 요청은 시간 초과로 fetch가 종료될 때까지 잠금을 보유한다. */
export async function authPost<T>(
    path: string, body?: object, headers: Record<string, string> = {}, signal?: AbortSignal
): Promise<T> {
    const timeout = AbortSignal.timeout(15000);
    const response = await fetch('/api/auth/' + path, {
        method: 'POST', credentials: 'same-origin', redirect: 'error',
        signal: signal ? AbortSignal.any([signal, timeout]) : timeout,
        headers: body ? { ...headers, 'Content-Type': 'application/json' } : headers,
        body: JSON.stringify(body)
    });
    if (response.status === 204) return undefined as T;
    // 서버 오류로 발급 결과를 확정할 수 없으면 진행 기록을 유지한다.
    if (response.status >= 500) throw new Error('서버 응답을 확인할 수 없습니다.');
    const result = await response.json();
    if (!response.ok || result.success !== true) {
        throw new AuthFailure(result.errorCode, result.message || '요청을 처리하지 못했습니다.',
            Number(response.headers.get('Retry-After')) || 0);
    }
    return result.data;
}

/** 공용 저장소에는 인증에 쓸 수 없는 변경값과 미완료 시도만 남긴다. */
function rotate(anonymous: boolean) {
    const value = btoa(String.fromCharCode(...crypto.getRandomValues(new Uint8Array(16))))
        .replaceAll('+', '-').replaceAll('/', '_').replaceAll('=', '');
    // 같은 만료를 복원한 탭들은 다시 알리지 않는다. 변경값을 마지막에 게시한다.
    if (anonymous) localStorage.setItem(SIGNED_OUT, value);
    else localStorage.removeItem(SIGNED_OUT);
    localStorage.removeItem(ONBOARDING);
    localStorage.setItem(REVISION, value);
    revision = value;
}

/** 저장소를 사용할 수 없으면 쿠키를 변경하기 전에 중단한다. */
function checkBrowser() {
    if (!navigator.locks) throw new Error(unsupported);
    for (const storage of [localStorage, sessionStorage]) {
        storage.setItem('yms-auth-probe', '1');
        storage.removeItem('yms-auth-probe');
        storage.removeItem('yms-auth');
    }
}

/** 발급 중 탭이 닫혔다면 서버에서 쿠키와 발급 결과를 대조한 후 복원한다. */
async function recover(): Promise<void> {
    const shared = localStorage.getItem(REVISION);
    const pending = localStorage.getItem(PENDING);
    if (pending && pending !== 'logout') {
        await authPost('session-issuance/resolve', undefined, { [issuanceHeader]: pending });
    }
    let session: Session | null = null;
    try {
        session = await authPost<Session>('session');
    } catch (error) {
        if (!(error instanceof AuthFailure && error.code === 'UNAUTHORIZED_SESSION')) throw error;
    }
    if (shared !== localStorage.getItem(REVISION)) return recover();
    const wasAnonymous = localStorage.getItem(SIGNED_OUT) === shared;
    if (pending || !shared || !/^[A-Za-z0-9_-]{22}$/.test(shared) || wasAnonymous !== (session === null)) {
        rotate(!session);
    } else revision = shared;
    localStorage.removeItem(PENDING);
    publish(session);
}

let restoring: Promise<void> | undefined;
/** 초기 진입과 다른 탭의 변경을 직렬화하고 일시 장애 시 재시도를 제공한다. */
export function restore() {
    if (restoring) return restoring;
    publish(null, 'loading');
    restoring = Promise.resolve().then(async () => {
        checkBrowser();
        await navigator.locks.request('yms-auth', recover);
    }).catch(error => {
        publish(null, 'error', error instanceof DOMException && error.name === 'SecurityError'
            || error.message === unsupported ? unsupported : '세션을 확인하지 못했습니다. 다시 시도해 주세요.');
    }).finally(() => { restoring = undefined; });
    return restoring;
}

/** 다른 탭에서 이미 변경한 인증 상태로 요청을 다시 제출하지 않는다. */
export function syncTabs() {
    try {
        if (localStorage.getItem(REVISION) !== revision || localStorage.getItem(PENDING)) void restore();
    } catch {
        publish(null, 'error', unsupported);
    }
}

/** 인증 변경값과 완료 단계만 알리고 다른 탭은 쿠키로 최신 동의 및 프로필 상태를 조회한다. */
export function announceOnboarding(owner: Pick<Session, 'sessionContext' | 'userId'>, step: 'policy' | 'profile') {
    if (sameSession(owner)) localStorage.setItem(ONBOARDING, revision + ':' + step);
}

/** 로그인 복원 중 도착한 완료 알림도 복원 후 확인하며, 업무 화면의 편집 상태는 유지한다. */
export async function syncOnboarding(signal: string | null) {
    if (!signal) return;
    if (restoring) await restoring;
    const session = current().session;
    if (!session || !sameSession(session)) return;
    const policyDone = signal === revision + ':policy' && session.policyConsentRequired;
    const profileDone = signal === revision + ':profile' && (session.policyConsentRequired || session.profileSetupRequired);
    if (policyDone || profileDone) await restore();
}

/** 로그인과 Google 이동을 같은 잠금에서 처리하고 시작 이후 변경된 세션은 건드리지 않는다. */
export function withAuthLock<T>(action: (revision: string, session: Session | null) => Promise<T>) {
    const expected = revision;
    return navigator.locks.request('yms-auth', { ifAvailable: true }, async lock => {
        if (!lock) throw new AuthFailure('BUSY', '다른 탭에서 인증 중입니다. 상태를 다시 확인해 주세요.');
        if (!expected || expected !== localStorage.getItem(REVISION) || localStorage.getItem(PENDING)) {
            void restore();
            throw new AuthFailure('CHANGED', '로그인 상태가 변경되었습니다. 다시 확인해 주세요.');
        }
        return action(expected, current().session);
    });
}

/** 메일 확인 대기 응답은 세션을 발급하지 않으므로 기존 브라우저 변경값을 유지한다. */
export async function changeSession(
    path: 'login' | 'signup/confirm' | 'logout' | 'google/complete' | 'google/confirm-email',
    body?: object, signal?: AbortSignal, startRevision?: string
) {
    // 복원 중 publish가 화면을 먼저 마운트해도 같은 탭의 복원 잠금이 풀린 뒤 자동 완료한다.
    if (path === 'google/complete' && restoring) await restoring;
    return withAuthLock(async (expected, before) => {
        signal?.throwIfAborted();
        const google = path.startsWith('google/');
        if (google && (before || (path === 'google/complete' && expected !== startRevision))) {
            throw new AuthFailure('CHANGED', '로그인 상태가 변경되었습니다. Google 로그인을 다시 시작해 주세요.');
        }
        if (path === 'signup/confirm' && before) {
            throw new AuthFailure('SIGNED_IN', '현재 계정에서 로그아웃한 뒤 가입을 계속해 주세요.');
        }
        try {
            let session: Session | null = null;
            if (path === 'logout') {
                if (!before) return;
                localStorage.setItem(PENDING, 'logout');
                await authPost(path, undefined, { [contextHeader]: before.sessionContext });
            } else {
                const { issuanceToken } = await authPost<{ issuanceToken: string }>('session-issuance', undefined, {}, signal);
                localStorage.setItem(PENDING, issuanceToken);
                // 링크가 교체되면 미확정 시도를 정리하고 이전 응답을 새 화면에 반영하지 않는다.
                signal?.throwIfAborted();
                const headers: Record<string, string> = { [issuanceHeader]: issuanceToken };
                if (google) headers['X-YMS-Auth-Revision'] = expected;
                const result = await authPost<Session | { emailVerificationRequired: true }>(path, body, headers, signal);
                signal?.throwIfAborted();
                if ('emailVerificationRequired' in result) {
                    localStorage.removeItem(PENDING);
                    return 'mail' as const;
                }
                session = result;
            }
            rotate(!session);
            localStorage.removeItem(PENDING);
            publish(session);
        } catch (error) {
            if (error instanceof AuthFailure && error.code !== 'AUTH_SESSION_CHANGED') {
                localStorage.removeItem(PENDING);
            } else {
                void restore();
            }
            throw error;
        }
    });
}

/** 401 복구 시 사용자와 서버 세션, 브라우저 변경값이 모두 같아야 한다. */
export function sameSession(original: Pick<Session, 'sessionContext' | 'userId'>) {
    const session = current().session;
    return session?.userId === original.userId && session.sessionContext === original.sessionContext
        && revision === localStorage.getItem(REVISION);
}

/** 동시 만료 요청은 첫 복원 결과를 공유한다. */
export async function refresh(original: Session) {
    return navigator.locks.request('yms-auth', () => refreshLocked(original, true));
}

/** 이미 yms-auth 잠금을 보유한 호출자가 같은 세션만 복원한다. */
async function refreshLocked(original: Session, background = false) {
    if (!sameSession(original) || localStorage.getItem(PENDING)) return false;
    if (current().session?.accessToken !== original.accessToken) return true;
    try {
        const next = await authPost<Session>('session', undefined, { [contextHeader]: original.sessionContext });
        if (!sameSession(original) || next.sessionContext !== original.sessionContext || next.userId !== original.userId) {
            void restore();
            return false;
        }
        publish(next);
        return true;
    } catch (error) {
        if (error instanceof AuthFailure && error.code === 'UNAUTHORIZED_SESSION') {
            if (!sameSession(original)) return false;
            rotate(true);
            publish(null);
        } else if (!background || error instanceof AuthFailure) {
            void restore();
        }
        // REST와 소켓의 백그라운드 갱신은 통신 장애만으로 탭 상태를 폐기하지 않는다.
        // 실패한 요청은 재전송하지 않고 다음 요청이나 소켓 재연결에서 다시 갱신한다.
        return false;
    }
}

/** Google 연결 시작은 쿠키를 변경하므로 복원과 재시도까지 기존 배타 잠금 안에서 수행한다. */
export async function startGoogleLink(original: Session) {
    const send = (session: Session) => authPost<{ authorizationUrl: string; attemptId?: never }>(
        'google/link', undefined, { Authorization: 'Bearer ' + session.accessToken }
    );
    try {
        return await send(original);
    } catch (error) {
        if (!(error instanceof AuthFailure) || error.code !== 'UNAUTHORIZED_SESSION') throw error;
        if (!await refreshLocked(original)) throw error;
        const session = current().session;
        if (!session || !sameSession(original)) throw error;
        return send(session);
    }
}
