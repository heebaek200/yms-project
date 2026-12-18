import { createContext, useContext, useEffect, useMemo, useSyncExternalStore, type ReactNode } from 'react';
import { current, subscribe, updateUser, type Session } from '../auth/authStorage';
import { changeSession, ONBOARDING, restore, REVISION, syncOnboarding, syncTabs } from '../auth/session';
import type { AuthUser } from '../types/auth';

type AuthContextValue = {
    user: Omit<Session, 'accessToken' | 'tokenType' | 'accessTokenExpiresAt'> | null;
    isAuthenticated: boolean;
    accessToken: string | null;
    tokenType: string | null;
    updateUser: (user: Partial<AuthUser>) => void;
    signOut: () => void;
};

const AuthContext = createContext<AuthContextValue | null>(null);

/** 세션 복원 전 업무 화면을 차단하고 세션 교체 시 하위 상태를 초기화한다. */
export default function AuthProvider({ children }: { children: ReactNode }) {
    const { session, phase, message } = useSyncExternalStore(subscribe, current);
    // 업무 컴포넌트에 넘기는 사용자 객체에는 인증 토큰을 포함하지 않는다.
    const user = useMemo(() => {
        if (!session) return null;
        const { userId, email, name, roles, profileSetupRequired, policyConsentRequired, sessionContext } = session;
        return { userId, email, name, roles, profileSetupRequired, policyConsentRequired, sessionContext };
    }, [session]);
    useEffect(() => {
        void restore();
        const changed = (event: StorageEvent) => {
            if (event.key === ONBOARDING) void syncOnboarding(event.newValue);
            if (event.key === REVISION || event.key === null) syncTabs();
        };
        window.addEventListener('storage', changed);
        window.addEventListener('pageshow', syncTabs);
        return () => {
            window.removeEventListener('storage', changed);
            window.removeEventListener('pageshow', syncTabs);
        };
    }, []);

    if (phase === 'loading') return <main role="status">로그인 상태를 확인하고 있습니다.</main>;
    if (phase === 'error') return <main role="alert">{message} <button onClick={() => void restore()}>다시 시도</button></main>;

    return (
        <AuthContext.Provider key={session?.sessionContext ?? 'anonymous'} value={{
            user,
            isAuthenticated: !!session,
            accessToken: session?.accessToken ?? null,
            tokenType: session?.tokenType ?? null,
            updateUser: data => session && updateUser(data, session.sessionContext),
            signOut: () => {
                void changeSession('logout').catch(() => window.alert('로그아웃 상태를 확인하고 다시 시도해 주세요.'));
            }
        }}>
            {children}
        </AuthContext.Provider>
    );
}

/** 현재 탭의 인증 상태와 세션 변경 동작을 제공한다. */
export function useAuth() {
    const context = useContext(AuthContext);
    if (!context) throw new Error('AuthProvider가 필요합니다.');
    return context;
}
