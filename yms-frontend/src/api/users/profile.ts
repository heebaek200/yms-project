import type { AuthUser, UserRole } from '../../types/auth';
import { readMockAccount, saveMockAccountProfile } from '../auth/mockAccounts';
import { updateMockWorkspaceMemberProfiles } from '../workspaces/members';
import type {
    ApiFailureResponse,
    ApiResponse,
    ApiSuccessResponse
} from '../types';

export type { ApiFieldError } from '../types';

export type ProfileData = {
    userId: number;
    email: string;
    name: string;
    roles: UserRole[];
};

export type ProfileResponse = ApiResponse<ProfileData>;

export type UpdateProfileRequest = {
    name: string;
    roles: UserRole[];
};

export type UpdateProfileSuccessData = {
    userId: number;
    name: string;
    roles: UserRole[];
};

export type UpdateProfileSuccessResponse =
    ApiSuccessResponse<UpdateProfileSuccessData>;
export type UpdateProfileFailureResponse = ApiFailureResponse;
export type UpdateProfileResponse = ApiResponse<UpdateProfileSuccessData>;

type AccountIdentity = Pick<AuthUser, 'userId' | 'email'>;

const accountNotFound: ApiFailureResponse = {
    success: false,
    errorCode: 'UNAUTHORIZED',
    message: '로그인 정보가 만료되었습니다. 다시 로그인해 주세요.',
    errors: null
};

/**
 * 현재 사용자의 프로필과 검색 필터에 사용할 전문 역할을 조회합니다.
 * 실제 연동 시 GET /api/users/me/profile 요청으로 교체할 Mock 함수입니다.
 */
export async function getProfile(user: AccountIdentity): Promise<ProfileResponse> {
    await new Promise(resolve => setTimeout(resolve, 500));
    const account = readMockAccount(user);
    if (!account) return accountNotFound;
    const { userId, email, name, roles } = account;
    return { success: true, data: { userId, email, name, roles } };
}

/**
 * 현재 사용자의 프로필을 수정하고 변경된 Mock 상태를 반환합니다.
 * 실제 연동 시 PATCH /api/users/me/profile 요청으로 교체할 함수입니다.
 */
export async function updateProfile(
    user: AccountIdentity,
    request: UpdateProfileRequest
): Promise<UpdateProfileResponse> {
    await new Promise(resolve => setTimeout(resolve, 500));

    const trimmedName = request.name.trim();

    // 이름과 역할은 최신 Profile REST API의 필수 업무 제약을 적용합니다.
    if (trimmedName.length < 2 || trimmedName.length > 50) {
        return {
            success: false,
            errorCode: 'INVALID_INPUT_VALUE',
            message: '입력값 검증에 실패했습니다.',
            errors: [
                {
                    field: 'name',
                    value: request.name,
                    reason: '이름은 2자 이상 50자 이하로 입력해 주세요.'
                }
            ]
        };
    }

    if (request.roles.length === 0) {
        return {
            success: false,
            errorCode: 'INVALID_INPUT_VALUE',
            message: '입력값 검증에 실패했습니다.',
            errors: [
                {
                    field: 'roles',
                    value: '',
                    reason: '하나 이상의 전문 역할을 선택해 주세요.'
                }
            ]
        };
    }

    // 전문 역할은 기능 권한이 아닌 검색·소개용 전역 분류로만 저장합니다.
    const account = saveMockAccountProfile(user, trimmedName, request.roles);
    if (!account) return accountNotFound;
    updateMockWorkspaceMemberProfiles(account);

    return {
        success: true,
        message: '프로필 정보가 수정되었습니다.',
        data: {
            userId: account.userId,
            name: account.name,
            roles: account.roles
        }
    };
}
