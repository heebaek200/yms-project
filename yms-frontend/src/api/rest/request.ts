import { requestApi } from '../client';
import { ApiClientError, normalizeApiError, toApiFailureResponse } from '../errors';
import type { ApiResponse } from '../types';
import { current } from '../../auth/authStorage';
import { sameSession } from '../../auth/session';

export const workspace = (id: number) => '/workspaces/' + id;
export const projectAccessEvent = 'yms:project-access';
export const membershipEvent = 'yms:membership';

/** 조합한 조회 결과와 실패를 화면의 공통 응답으로 변환한다. */
export async function result<T>(load: () => Promise<T>): Promise<ApiResponse<T>> {
    try {
        return { success: true, data: await load() };
    } catch (error) {
        return toApiFailureResponse<never>(error);
    }
}

/** 업무 API는 권한 오류를 해당 세션의 제작팀 재검증에 전달한다. */
export async function send<T, E = never>(url: string, method = 'GET', data?: unknown, params?: object): Promise<ApiResponse<T, E>> {
    try {
        const response = await requestApi<T>({ url, method, data, params });
        if (response?.success !== true || !('data' in response)) {
            throw new ApiClientError({ kind: 'SERVER', status: 502, errorCode: 'HTTP_502',
                message: '서버 응답을 확인할 수 없습니다.' });
        }
        return response;
    } catch (error) {
        const failure = normalizeApiError(error);
        if (url !== '/workspaces' && failure.errorCode !== 'YOUTUBE_VIDEO_NOT_FOUND' && (failure.status === 403 || failure.status === 404)) {
            window.dispatchEvent(new Event(membershipEvent));
        }
        const project = /^\/projects\/(\d+)/.exec(url);
        if (project && ['FORBIDDEN_PROJECT_ACCESS', 'PROJECT_NOT_FOUND', 'INSUFFICIENT_PROJECT_PERMISSIONS'].includes(failure.errorCode)) {
            window.dispatchEvent(new CustomEvent(projectAccessEvent, { detail: {
                id: Number(project[1]), denied: failure.errorCode !== 'INSUFFICIENT_PROJECT_PERMISSIONS'
            } }));
        }
        const response = toApiFailureResponse<E>(failure);
        if (method !== 'GET' && !failure.errorCode.startsWith('YOUTUBE_') && (failure.status === null || failure.status >= 500 || failure.status === 408)) {
            response.message = '저장 결과를 확인할 수 없습니다. 다시 요청하기 전에 최신 내역을 조회해 주세요.';
        }
        return response;
    }
}

/** 연속 조회 중 한 요청이라도 실패하면 불완전한 목록을 반환하지 않는다. */
export async function read<T>(url: string, params?: object): Promise<T> {
    const response = await send<T>(url, 'GET', undefined, params);
    if (!response.success) throw new ApiClientError({
        kind: 'SERVER', ...response, fieldErrors: response.errors
    });
    return response.data;
}

/** 그룹과 귀속 선택지는 서버가 반환한 전체 건수까지 페이지를 읽는다. */
export async function allPages<T>(url: string, params: object = {}): Promise<T[]> {
    const owner = current().session;
    const items: T[] = [];
    for (let page = 1; ; page++) {
        if (!owner || !sameSession(owner)) throw new Error('로그인 상태가 변경되었습니다.');
        const part = await read<{ items: T[]; totalCount: number }>(url, { ...params, page, size: 100 });
        items.push(...part.items);
        if (items.length >= part.totalCount || !part.items.length) return items;
    }
}
