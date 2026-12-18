import { authPost, changeSession } from './session';

function validId(value: unknown): value is string {
    return typeof value === 'string' && /^[1-9]\d*$/.test(value) && Number.isSafeInteger(Number(value));
}

/** 초대 ID만 허용하고 외부 경로나 임의의 복귀 URL은 사용하지 않는다. */
export function invitationId(search: string) {
    const ids = new URLSearchParams(search).getAll('invitationId');
    return ids.length === 1 && validId(ids[0]) ? ids[0] : '';
}

/** 최초 요청과 재발송 모두 메일로 전달할 초대 번호만 선택적으로 보낸다. */
export async function requestSignup(email: string, search: string) {
    const id = invitationId(search);
    await authPost('signup', id ? { email, invitationId: Number(id) } : { email });
}

/** 이메일과 Google 가입 모두 메일에서 전달된 번호만 사용하여 본인의 초대로 복귀한다. */
export function signupDestination(search: string) {
    const id = invitationId(search);
    return id ? '/workspaces?invitationId=' + id : '/';
}

/** 신청 탭을 닫아도 확인 링크의 초대 번호로 복귀한다. 실제 초대는 로그인 후 서버 목록에서 확인한다. */
export async function confirmSignup(
    input: { token: string; name: string; password: string }, signal?: AbortSignal, search = ''
) {
    await changeSession('signup/confirm', input, signal);
    signal?.throwIfAborted();
    return signupDestination(search);
}

/** 새 가입 링크의 토큰을 메모리로 옮긴 뒤 주소에서 제거하고 이전 폼의 진행 중인 요청을 취소한다. */
export function createConfirmationLinks(browser: Window) {
    const listeners = new Set<() => void>();
    let controller = new AbortController();
    let link = { key: 0, token: '', signal: controller.signal };

    function readLink() {
        const { pathname, hash } = browser.location;
        if (!['/signup/confirm', '/signup/google/confirm'].includes(pathname) || !hash) return;
        const tokens = new URLSearchParams(hash.slice(1)).getAll('token');
        const id = invitationId(browser.location.search);
        browser.history.replaceState(browser.history.state, '', id ? pathname + '?invitationId=' + id : pathname);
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
