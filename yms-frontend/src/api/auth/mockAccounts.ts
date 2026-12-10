import type { AuthSession, AuthUser } from '../../types/auth';

type MockAccount = {
    user: AuthUser;
    passwordDigest?: string;
    sessionToken: string;
};

export const MOCK_ACCOUNT_TOKEN_PREFIX = 'mock-new-account:';
export const MOCK_DEMO_TOKEN = 'mock-access-token';
const reservedEmails = new Set(['co-owner@yms.test', 'admin@yms.test', 'left@yms.test', 'removed@yms.test']);
const accounts = new Map<string, MockAccount>([
    ['test@test.com', { user: { userId: 24601, email: 'test@test.com', name: '테스트 사용자', roles: ['CREATOR', 'EDITOR'], profileSetupRequired: false }, sessionToken: MOCK_DEMO_TOKEN }],
    ['editor@yms.test', { user: { userId: 24604, email: 'editor@yms.test', name: '이편집', roles: ['EDITOR', 'THUMBNAILER'], profileSetupRequired: false }, sessionToken: MOCK_DEMO_TOKEN }],
    ['creator@sample.test', { user: { userId: 24621, email: 'creator@sample.test', name: '샘플 크리에이터', roles: ['CREATOR'], profileSetupRequired: false }, sessionToken: MOCK_DEMO_TOKEN }]
]);
const userSeed = crypto.getRandomValues(new Uint32Array(2));
let nextUserId = 100_000 + userSeed[0] * 256 + (userSeed[1] & 255);

/** 가입·로그인·초대에서 같은 이메일 키를 사용합니다. */
export function normalizeAccountEmail(email: string): string {
    return email.trim().toLowerCase();
}

/** 계정과 인증 정보는 탭 메모리에만 유지하고 입력한 비밀번호는 저장하지 않습니다. */
async function digestPassword(email: string, password: string) {
    const data = new TextEncoder().encode(`${email}\0${password}`);
    const digest = await crypto.subtle.digest('SHA-256', data);
    return Array.from(new Uint8Array(digest), byte => byte.toString(16).padStart(2, '0')).join('');
}

/** 프로필 배열과 인증 정보를 저장소 참조 없이 반환합니다. */
function toSession(account: MockAccount): AuthSession {
    return { ...account.user, roles: [...account.user.roles], accessToken: account.sessionToken, tokenType: 'Bearer' };
}

/** 중복 검증과 계정 생성을 같은 동기 구간에서 처리합니다. */
export async function registerMockAccount(email: string, name: string, password: string) {
    const passwordDigest = await digestPassword(email, password);
    if (accounts.has(email) || reservedEmails.has(email)) return null;
    const account: MockAccount = {
        user: { userId: nextUserId++, email, name, roles: [], profileSetupRequired: true },
        passwordDigest,
        sessionToken: `${MOCK_ACCOUNT_TOKEN_PREFIX}${crypto.randomUUID()}`
    };
    accounts.set(email, account);
    return toSession(account);
}

/** 등록한 자격으로 로그인하고 계정의 최신 프로필을 응답합니다. */
export async function authenticateMockAccount(email: string, password: string) {
    const account = accounts.get(email);
    if (!account) return null;
    const valid = account.passwordDigest === undefined ? password === '123456' : account.passwordDigest === await digestPassword(email, password);
    return valid ? toSession(account) : null;
}

/** 공용 데모 세션의 최신 프로필을 이 탭의 계정에 반영합니다. */
export function restoreMockDemoProfile(user: AuthUser): boolean {
    const account = accounts.get(normalizeAccountEmail(user.email));
    if (account?.sessionToken !== MOCK_DEMO_TOKEN || account.user.userId !== user.userId) return false;
    account.user = { ...account.user, name: user.name, roles: [...user.roles], profileSetupRequired: user.profileSetupRequired };
    return true;
}

/** 인증된 계정의 프로필을 사용자 ID와 이메일로 함께 확인합니다. */
export function readMockAccount(user: Pick<AuthUser, 'userId' | 'email'>) {
    const account = accounts.get(normalizeAccountEmail(user.email));
    return account?.user.userId === user.userId ? { ...account.user, roles: [...account.user.roles] } : null;
}

/** 현재 계정의 프로필과 최초 설정 완료 여부를 함께 갱신합니다. */
export function saveMockAccountProfile(user: Pick<AuthUser, 'userId' | 'email'>, name: string, roles: AuthUser['roles']) {
    const account = accounts.get(normalizeAccountEmail(user.email));
    if (account?.user.userId !== user.userId) return null;
    account.user = { ...account.user, name, roles: [...roles], profileSetupRequired: false };
    return { ...account.user, roles: [...account.user.roles] };
}
