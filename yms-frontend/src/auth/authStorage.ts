import type { AuthUser } from '../types/auth';
import { MOCK_ACCOUNT_TOKEN_PREFIX, MOCK_DEMO_TOKEN, restoreMockDemoProfile } from '../api/auth/mockAccounts';

export type StoredAuth = {
    user: AuthUser;
    accessToken: string;
    tokenType: string;
};

export const AUTH_EXPIRED_EVENT = 'yms:auth-expired';

export const AUTH_STORAGE_KEY = 'yms-auth';
export const AUTH_SESSION_CHANGE_KEY = 'yms-auth-session-change';
let tabAuth: { session: StoredAuth; revision: string } | null = null;

/** 인증 정보 없이 다른 탭에 로그인 전환 또는 로그아웃 사실을 알립니다. */
function announceSessionChange() {
    const revision = crypto.getRandomValues(new Uint32Array(4)).join('-');
    localStorage.setItem(AUTH_SESSION_CHANGE_KEY, revision);
    return revision;
}

/**
 * 저장된 값이 Axios Authorization에 사용할 수 있는 인증 세션인지 확인합니다.
 * 최소 필수 값만 검증하여 손상되거나 이전 형식인 sessionStorage 값을 차단합니다.
 * 유효하지 않은 값은 호출부에서 제거한 뒤 비로그인 상태로 처리합니다.
 */
function isStoredAuth(value: unknown): value is StoredAuth {
    if (!value || typeof value !== 'object') {
        return false;
    }

    const candidate = value as Partial<StoredAuth>;

    return typeof candidate.accessToken === 'string'
        && candidate.accessToken.length > 0
        && typeof candidate.tokenType === 'string'
        && candidate.tokenType.length > 0
        && !!candidate.user
        && typeof candidate.user.userId === 'number'
        && typeof candidate.user.email === 'string'
        && typeof candidate.user.name === 'string'
        && Array.isArray(candidate.user.roles)
        && typeof candidate.user.profileSetupRequired === 'boolean';
}

/**
 * 공용 세션 또는 이 탭에서 발급한 Mock 세션을 조회합니다.
 * 공유 로그인·로그아웃이 발생하면 이전 탭 세션을 폐기합니다.
 */
export function loadStoredAuth(): StoredAuth | null {
    sessionStorage.removeItem(AUTH_STORAGE_KEY);
    sessionStorage.removeItem('yms-mock-account-session');
    const storedValue = localStorage.getItem(AUTH_STORAGE_KEY);
    if (!storedValue && tabAuth && tabAuth.revision === localStorage.getItem(AUTH_SESSION_CHANGE_KEY)) return tabAuth.session;
    tabAuth = null;
    if (!storedValue) return null;

    try {
        const parsedValue: unknown = JSON.parse(storedValue);

        if (isStoredAuth(parsedValue)) {
            const token = parsedValue.accessToken;
            if (!token.startsWith(MOCK_ACCOUNT_TOKEN_PREFIX)
                && (token !== MOCK_DEMO_TOKEN || restoreMockDemoProfile(parsedValue.user))) {
                return parsedValue;
            }
        }
    } catch {
        // 파싱 실패도 아래 공통 정리 경로에서 제거합니다.
    }

    if (localStorage.getItem(AUTH_STORAGE_KEY) === storedValue) localStorage.removeItem(AUTH_STORAGE_KEY);
    return null;
}

/**
 * 신규 Mock 세션은 탭 메모리에 저장하고 공용 계정은 브라우저 저장소에서 공유합니다.
 * 같은 신규 계정의 프로필 변경은 탭 세션만 갱신합니다.
 */
export function saveStoredAuth(storedAuth: StoredAuth) {
    if (storedAuth.accessToken.startsWith(MOCK_ACCOUNT_TOKEN_PREFIX)) {
        const current = loadStoredAuth();
        if (tabAuth && current?.accessToken === storedAuth.accessToken) {
            tabAuth.session = storedAuth;
            return;
        }
        localStorage.removeItem(AUTH_STORAGE_KEY);
        tabAuth = { session: storedAuth, revision: announceSessionChange() };
        return;
    }
    tabAuth = null;
    localStorage.setItem(
        AUTH_STORAGE_KEY,
        JSON.stringify(storedAuth)
    );
}

/**
 * 로그아웃 또는 인증 만료 시 브라우저 공용 인증 세션을 제거합니다.
 * localStorage 변경은 다른 탭에도 전달되며 이전 sessionStorage 값도 함께 정리합니다.
 * 값이 이미 없더라도 동일하게 완료되는 멱등 동작입니다.
 */
export function clearStoredAuth() {
    tabAuth = null;
    localStorage.removeItem(AUTH_STORAGE_KEY);
    sessionStorage.removeItem(AUTH_STORAGE_KEY);
    announceSessionChange();
}

/**
 * API 인터셉터가 React Context에 의존하지 않고 인증 헤더 값을 조회합니다.
 * 유효한 세션이면 tokenType과 accessToken을 결합할 수 있는 최소 정보만 반환합니다.
 * 저장 정보가 없거나 손상됐으면 null을 반환합니다.
 */
export function getStoredAuthorization() {
    const storedAuth = loadStoredAuth();

    return storedAuth
        ? {
            accessToken: storedAuth.accessToken,
            tokenType: storedAuth.tokenType
        }
        : null;
}

/**
 * Axios에서 감지한 인증 만료를 React 인증 상태에 전달합니다.
 * 저장소를 먼저 비운 뒤 전역 이벤트를 발생시켜 보호 라우트가 로그인 화면으로 전환됩니다.
 * 로그인 자격 증명 실패처럼 세션 만료가 아닌 401에는 호출하지 않습니다.
 */
export function notifyAuthExpired() {
    clearStoredAuth();
    window.dispatchEvent(new Event(AUTH_EXPIRED_EVENT));
}
