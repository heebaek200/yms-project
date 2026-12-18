import { publish } from '../src/auth/authStorage.ts';

/** 업무 Mock 시나리오의 두 사용자를 인증 서버 호출 없이 준비한다. */
export function login({ email }) {
    const editor = email === 'editor@yms.test';
    return { success: true, data: {
        userId: editor ? 24604 : 24601, email, name: editor ? '이편집' : '테스트 사용자',
        roles: editor ? ['EDITOR', 'THUMBNAILER'] : ['CREATOR', 'EDITOR'],
        accessToken: crypto.randomUUID(), tokenType: 'Bearer', profileSetupRequired: false
    } };
}

export function saveStoredAuth({ user, accessToken, tokenType }) {
    publish({ ...user, accessToken, tokenType, sessionContext: crypto.randomUUID(), policyConsentRequired: false });
}

export function clearStoredAuth() {
    publish(null);
}
