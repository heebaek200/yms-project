import axios, { type AxiosRequestConfig, type InternalAxiosRequestConfig } from 'axios';
import { current, publish } from '../auth/authStorage';
import { refresh, sameSession, restore } from '../auth/session';
import { normalizeApiError } from './errors';
import type { ApiSuccessResponse } from './types';

type Request = InternalAxiosRequestConfig & {
    owner?: { userId: number; sessionContext: string };
    retried?: boolean;
};

/** 동일 출처 API만 사용하여 인증 헤더가 외부로 전달되지 않게 한다. */
export const apiClient = axios.create({
    baseURL: '/api', timeout: 10000, headers: { Accept: 'application/json' }
});

const changed = () => new Error('세션이 변경되었습니다. 다시 확인해 주세요.');

/** 재시도 시에도 최초 요청의 세션을 유지한다. */
apiClient.interceptors.request.use((config: Request) => {
    const session = current().session;
    if (config.baseURL !== '/api' || !config.url?.startsWith('/') || config.url.startsWith('//')) throw changed();
    if (config.owner && !sameSession(config.owner)) throw changed();
    if (session) {
        if (!sameSession(session)) throw changed();
        config.owner = { userId: session.userId, sessionContext: session.sessionContext };
        config.headers.set('Authorization', 'Bearer ' + session.accessToken);
    }
    return config;
}, error => { throw error; }, { synchronous: true });

/** 계정 교체 전 응답을 버리고 인증 단계에서 거부된 요청만 한 번 재전송한다. */
apiClient.interceptors.response.use(response => {
    const { owner } = response.config as Request;
    if (owner && !sameSession(owner)) throw changed();
    return response;
}, async error => {
    const failure = normalizeApiError(error);
    const config: Request | undefined = error.config;
    const session = current().session;
    if (!config?.owner) throw failure;
    if (!session || !sameSession(config.owner)) throw changed();
    if (failure.status === 403 && failure.errorCode === 'POLICY_CONSENT_REQUIRED') {
        publish({ ...session, policyConsentRequired: true });
    }
    if (failure.status === 401 && failure.errorCode === 'UNAUTHORIZED_SESSION') {
        if (config.retried) void restore();
        else if ((config.headers.get('Authorization') !== 'Bearer ' + session.accessToken || await refresh(session))
                && sameSession(config.owner)) {
            config.retried = true;
            return apiClient.request(config);
        }
    }
    throw failure;
});

/** 성공 응답에서 HTTP 메타데이터를 제거한다. */
export async function requestApi<TData>(config: AxiosRequestConfig): Promise<ApiSuccessResponse<TData>> {
    return (await apiClient.request<ApiSuccessResponse<TData>>(config)).data;
}

/** 응답 본문이 없는 요청을 동일한 세션 정책으로 처리한다. */
export async function requestApiWithoutData(config: AxiosRequestConfig): Promise<void> {
    await apiClient.request(config);
}
