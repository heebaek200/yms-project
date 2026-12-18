import { AuthFailure, authPost, changeSession, REVISION, startGoogleLink, withAuthLock } from './session';
import { invitationId } from './signup';

const ATTEMPT = 'yms-google-attempt';
const RETRY = 'yms-google-retry';
const idPattern = /^[A-Za-z0-9_-]{22}$/;
const changed = '다른 탭에서 로그인 상태가 변경됐습니다. 현재 계정을 확인해 주세요.';
export const linkRequired = '이미 가입한 이메일입니다. 이메일로 로그인한 뒤 프로필 설정에서 Google 계정을 연결해 주세요.';

type Attempt = { revision: string; attemptId: string; invitation: string; expiresAt: number };

/** 쿠키와 별도로 탭별 시작 정보를 저장하고 Google 인증 화면으로 이동한다. */
export function startGoogle(link: boolean) {
    return withAuthLock(async (revision, session) => {
        if (link !== !!session) throw new AuthFailure('CHANGED', changed);
        const expiresAt = Date.now() + 10 * 60_000;
        const result = session ? await startGoogleLink(session) :
            await authPost<{ authorizationUrl: string; attemptId: string }>(
                'google/start', undefined, { 'X-YMS-Auth-Revision': revision }
            );
        const url = new URL(result.authorizationUrl);
        if (url.origin !== 'https://accounts.google.com' || url.username || url.password
            || (!link && !idPattern.test(result.attemptId ?? ''))) throw new Error();
        if (revision !== localStorage.getItem(REVISION)) throw new AuthFailure('CHANGED', changed);
        sessionStorage.removeItem(RETRY);
        sessionStorage.setItem(ATTEMPT, JSON.stringify({
            revision, attemptId: link ? '' : result.attemptId, invitation: invitationId(location.search), expiresAt
        }));
        location.assign(url.href);
    });
}

/** 재시도는 동일 탭·로그인 상태·초대 경로에서 사용자가 다시 누르는 경우만 허용한다. */
function readRetry(pathname: string, search: string) {
    try {
        const raw = sessionStorage.getItem(RETRY);
        if (!raw) return;
        const attempt: Attempt = JSON.parse(raw);
        if (attempt && idPattern.test(attempt.attemptId) && attempt.revision === localStorage.getItem(REVISION)
            && Number.isFinite(attempt.expiresAt) && attempt.expiresAt > Date.now()) {
            const id = invitationId(search);
            if (attempt.invitation === id && pathname === (id ? '/workspaces' : '/')) {
                return { status: 'retry', attempt };
            }
            return;
        }
        sessionStorage.removeItem(RETRY);
    } catch {
        // 저장소 접근이 차단된 경우 세션 복원 화면에서 안내한다.
    }
}

/** 라우터 생성 전에 결과 표시만 남기고 탭의 시도는 한 번만 꺼낸다. */
export function readGoogleReturn(browser: Window) {
    const { pathname, search } = browser.location;
    const values = new URLSearchParams(search).getAll('google');
    if (!values.length) return readRetry(pathname, search);
    if (pathname !== '/' && pathname !== '/profile-setup') return;
    const status = values.length === 1 ? values[0] : 'failed';
    let attempt: Attempt | undefined;
    try {
        const raw = sessionStorage.getItem(ATTEMPT);
        sessionStorage.removeItem(ATTEMPT);
        const saved = raw && JSON.parse(raw);
        if (saved && idPattern.test(saved.revision) && saved.revision === localStorage.getItem(REVISION)
            && (pathname === '/' ? idPattern.test(saved.attemptId) : saved.attemptId === '')) attempt = saved;
    } catch {
        // 저장소 사용 불가 시 현재 세션을 변경하지 않는다.
    }
    const id = invitationId('?invitationId=' + encodeURIComponent(attempt?.invitation ?? ''));
    const target = id && pathname === '/' ? '/workspaces?invitationId=' + id : pathname;
    browser.history.replaceState(browser.history.state, '', target);
    return { status, attempt };
}

/** StrictMode가 효과를 다시 실행해도 동일한 완료 요청을 공유한다. 제한·잠금 충돌만 수동 재시도한다. */
export function googleCompletion(attempt: Attempt) {
    let request: ReturnType<typeof changeSession> | undefined;
    return () => {
        if (request) return request;
        sessionStorage.removeItem(RETRY);
        if (!Number.isFinite(attempt.expiresAt) || attempt.expiresAt <= Date.now()) {
            return Promise.reject(new AuthFailure('INVALID_GOOGLE_RESULT', '인증이 만료됐습니다.'));
        }
        const id = invitationId('?invitationId=' + encodeURIComponent(attempt.invitation ?? ''));
        const body = { attemptId: attempt.attemptId, ...(id ? { invitationId: Number(id) } : {}) };
        request = changeSession('google/complete', body, undefined, attempt.revision)
            .catch(error => {
                if (canRetryGoogle(error)) {
                    request = undefined;
                    if (attempt.revision === localStorage.getItem(REVISION)) {
                        sessionStorage.setItem(RETRY, JSON.stringify(attempt));
                    }
                }
                throw error;
            });
        return request;
    };
}

/** 서버가 완료 결과를 소비하지 않은 경우만 같은 시도로 다시 요청한다. */
export function canRetryGoogle(error: unknown) {
    return error instanceof AuthFailure && ['BUSY', 'AUTH_RATE_LIMITED'].includes(error.code);
}

/** 오류 응답의 원문이나 URL을 노출하지 않고 다음 동작을 안내한다. */
export function googleError(error: unknown) {
    if (error instanceof AuthFailure) {
        switch (error.code) {
            case 'GOOGLE_LINK_REQUIRED': return linkRequired;
            case 'INVALID_SIGNUP_TOKEN': return '만료되었거나 다른 브라우저에서 연 링크입니다. Google 로그인을 다시 시작해 주세요.';
            case 'INVALID_GOOGLE_RESULT': return '만료되었거나 이미 사용한 인증입니다. Google 로그인을 다시 시작해 주세요.';
            case 'GOOGLE_SIGNUP_CONFLICT': return '이미 연결된 Google 계정입니다. Google 로그인을 다시 시작해 주세요.';
            case 'AUTH_RATE_LIMITED': return '요청이 많습니다. 잠시 후 다시 시도해 주세요.';
            case 'BUSY': return error.message;
            case 'AUTH_SESSION_CHANGED':
            case 'CHANGED': return changed;
            case 'UNAUTHORIZED_SESSION': return '이메일로 다시 로그인한 뒤 연결해 주세요.';
        }
    }
    return 'Google 인증을 진행하지 못했습니다. 다시 시도해 주세요.';
}
