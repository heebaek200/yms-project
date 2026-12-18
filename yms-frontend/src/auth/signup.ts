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
export async function requestSignup(email: string, search: string) {
    const revision = localStorage.getItem(REVISION);
    const id = invitationId(search);
    await authPost('signup', { email });
    if (!revision || revision !== localStorage.getItem(REVISION)) return;
    if (!id) {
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
export async function confirmSignup(input: { token: string; name: string; password: string }) {
    const destination = signupDestination();
    await changeSession('signup/confirm', input);
    sessionStorage.removeItem(DESTINATION);
    return destination;
}
