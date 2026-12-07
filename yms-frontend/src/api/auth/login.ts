import type { AuthSession } from '../../types/auth';
import { authenticateMockAccount, normalizeAccountEmail } from './mockAccounts';
import type {
    ApiFailureResponse,
    ApiResponse,
    ApiSuccessResponse
} from '../types';
export type { ApiFieldError } from '../types';
// 로그인 Mock API

export type LoginSuccessData = AuthSession;

export type LoginRequest = {
    email: string;
    password: string;
};

export type LoginSuccessResponse = ApiSuccessResponse<LoginSuccessData>;
export type LoginFailureResponse = ApiFailureResponse;
export type LoginResponse = ApiResponse<LoginSuccessData>;

/** 가입 정보와 저장한 프로필을 사용해 Mock 세션을 발급합니다. */
export async function login(
    request: LoginRequest
): Promise<LoginResponse> {
    // TODO: 백엔드 완성 후 axios 호출로 교체

    await new Promise(resolve => setTimeout(resolve, 500));

    const session = await authenticateMockAccount(normalizeAccountEmail(request.email), request.password);

    if (session) {
        return {
            success: true,
            message: '로그인에 성공했습니다.',
            data: session
        };
    }
    return {
        success: false,
        errorCode: 'INVALID_CREDENTIALS',
        message: '이메일 또는 비밀번호가 올바르지 않습니다.',
        errors: null
    };
}
