// 유저 역할 범위
export type UserRole =
    | 'CREATOR'
    | 'PLANNER'
    | 'WRITER'
    | 'VIDEOGRAPHER'
    | 'EDITOR'
    | 'THUMBNAILER';

export type AuthUser = {
    userId: number;
    email: string;
    name: string;
    roles: UserRole[];
    profileSetupRequired: boolean;
};
export type AuthSession = AuthUser & {
    sessionContext: string;
    accessToken: string;
    tokenType: string;
    accessTokenExpiresAt: string;
    policyConsentRequired: boolean;
};
