import type { AuthUser } from '../../types/auth';
import { requestApi } from '../client';
import { toApiFailureResponse } from '../errors';

type Profile = Pick<AuthUser, 'name' | 'roles'>;

/** 로그인 세션에 연결된 사용자만 조회한다. */
export function getProfile() {
    return requestApi<Profile & { googleLinked: boolean }>({ url: '/users/me/profile' }).catch(toApiFailureResponse);
}

/** 최초 역할 저장 여부는 서버 판정값을 사용한다. */
export function updateProfile(data: Profile) {
    return requestApi<Profile & { profileSetupRequired: boolean }>({
        method: 'PATCH', url: '/users/me/profile', data
    }).catch(toApiFailureResponse);
}
