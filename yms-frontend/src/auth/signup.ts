import { authPost, changeSession, REVISION } from './session';

const DESTINATION = 'yms-signup-invitation';
const LINK_LIFETIME = 30 * 60 * 1000;

function validId(value: unknown): value is string {
    return typeof value === 'string' && /^[1-9]\d*$/.test(value) && Number.isSafeInteger(Number(value));
}

/** 초대 ID만 허용하고 외부 경로나 임의의 복귀 URL은 사용하지 않는다. */
export function invitationId(search: string) {
    const ids = new URLSearchParams(search).getAll('invitationId');
    return ids.length === 1 && validId(ids[0]) ? ids[0] : '';
}

/** 메일 접수 후 같은 탭에서 확인할 초대 번호만 인증 변경값에 연결한다. */
export async function requestSignup(email: string, search: string, resend = false) {
    const revision = localStorage.getItem(REVISION);
    const id = invitationId(search);
    await authPost('signup', { email });
    if (!revision || revision !== localStorage.getItem(REVISION)) return;
    if (!id) {
        // 재발송 화면에는 쿼리가 없다. 기존 초대의 유효기간과 인증 범위는 연장하지 않는다.
        if (resend && !search && signupDestination() !== '/') return;
        sessionStorage.removeItem(DESTINATION);
        return;
    }
    sessionStorage.setItem(DESTINATION, JSON.stringify({ id, revision, expires: Date.now() + LINK_LIFETIME }));
}

/** 만료되었거나 다른 로그인 상태에서 남긴 목적지는 폐기한다. */
export function signupDestination(now = Date.now()) {
    const saved = sessionStorage.getItem(DESTINATION);
    if (saved) {
        try {
            const { id, revision, expires } = JSON.parse(saved);
            if (validId(id)
                && revision && revision === localStorage.getItem(REVISION)
                && Number.isFinite(expires) && expires > now) {
                return '/workspaces?invitationId=' + id;
            }
        } catch {
            // 손상된 브라우저 데이터로 가입 자체를 차단하지 않는다.
        }
        sessionStorage.removeItem(DESTINATION);
    }
    return '/';
}

/** 세션이 바뀌기 전에 목적지를 확인하고 가입 성공 시에만 소비한다. */
export async function confirmSignup(input: { token: string; name: string; password: string }, signal?: AbortSignal) {
    const destination = signupDestination();
    await changeSession('signup/confirm', input, signal);
    signal?.throwIfAborted();
    sessionStorage.removeItem(DESTINATION);
    return destination;
}

/** 새 가입 링크의 토큰을 메모리로 옮긴 뒤 주소에서 제거하고 이전 폼의 진행 중인 요청을 취소한다. */
export function createConfirmationLinks(browser: Window) {
    const listeners = new Set<() => void>();
    let controller = new AbortController();
    let link = { key: 0, token: '', signal: controller.signal };

    function readLink() {
        const { pathname, hash } = browser.location;
        if (pathname !== '/signup/confirm' || !hash) return;
        const tokens = new URLSearchParams(hash.slice(1)).getAll('token');
        browser.history.replaceState(browser.history.state, '', pathname);
        controller.abort();
        controller = new AbortController();
        const token = tokens.length === 1 && /^[A-Za-z0-9_-]{43}$/.test(tokens[0]) ? tokens[0] : '';
        link = { key: link.key + 1, token, signal: controller.signal };
        listeners.forEach(listener => listener());
    }

    readLink();
    browser.addEventListener('popstate', readLink);
    browser.addEventListener('hashchange', readLink);
    return {
        snapshot: () => link,
        subscribe(listener: () => void) {
            listeners.add(listener);
            return () => { listeners.delete(listener); };
        },
        dispose() {
            controller.abort();
            browser.removeEventListener('popstate', readLink);
            browser.removeEventListener('hashchange', readLink);
            listeners.clear();
        }
    };
}
