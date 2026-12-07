import type { AuthSession } from '../../types/auth';
import type {
    ApiFailureResponse,
    ApiFieldError,
    ApiResponse,
    ApiSuccessResponse
} from '../types';
import { normalizeAccountEmail, registerMockAccount } from './mockAccounts';
import { isValidEmail, isValidName, isValidPassword } from '../../utils/validation';
export type { ApiFieldError } from '../types';
// 회원가입 Mock API

export type SignupSuccessData = AuthSession;

export type SignupRequest = {
    email: string;
    password: string;
    name: string;
};

export type SignupSuccessResponse = ApiSuccessResponse<SignupSuccessData>;
export type SignupFailureResponse = ApiFailureResponse;
export type SignupResponse = ApiResponse<SignupSuccessData>;

/** 가입 계약을 검증한 뒤 같은 탭에서 다시 로그인할 수 있는 Mock 계정을 등록합니다. */
export async function signup(
    request: SignupRequest
): Promise<SignupResponse> {
    // TODO: 백엔드 완성 후 axios 호출로 교체

    await new Promise(resolve => setTimeout(resolve, 500));

    const email = normalizeAccountEmail(request.email);
    const name = request.name.trim();
    const errors: ApiFieldError[] = [];
    if (!isValidEmail(email)) {
        errors.push({ field: 'email', value: email, reason: '올바른 이메일 주소를 입력해 주세요.' });
    }
    if (!isValidPassword(request.password)) {
        errors.push({ field: 'password', value: null, reason: '비밀번호는 6자 이상 100자 이하로 입력해 주세요.' });
    }
    if (!isValidName(name)) {
        errors.push({ field: 'name', value: name, reason: '이름은 2자 이상 50자 이하로 입력해 주세요.' });
    }
    if (errors.length) {
        return { success: false, errorCode: 'INVALID_INPUT_VALUE', message: '입력값 검증에 실패했습니다.', errors };
    }

    if (typeof crypto.subtle?.digest !== 'function' || typeof crypto.randomUUID !== 'function') {
        return {
            success: false,
            errorCode: 'MOCK_SECURE_CONTEXT_REQUIRED',
            message: '테스트 계정 가입은 localhost 또는 HTTPS에서 할 수 있습니다. 접속 주소를 확인해 주세요.',
            errors: null
        };
    }

    const session = await registerMockAccount(email, name, request.password);
    if (!session) {
        return {
            success: false,
            errorCode: 'DUPLICATE_EMAIL',
            message: '이미 가입된 이메일 주소입니다.',
            errors: [
                {
                    field: 'email',
                    value: email,
                    reason: '이미 가입된 이메일 주소입니다.'
                }
            ]
        };
    }

    return {
        success: true,
        message: '회원가입이 완료되었습니다.',
        data: session
    };
}
