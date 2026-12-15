import type { ApiResponse } from '../types';

/** 제작팀 멤버·발송 초대 목록에서 현재 조건에 해당하는 한 페이지입니다. */
export type WorkspaceListPage<T> = {
    items: T[];
    totalCount: number;
    page: number;
    size: number;
};

/** 필터와 정렬을 마친 목록에서 요청한 페이지를 반환하고 사라진 마지막 페이지를 보정합니다. */
export function workspaceListPage<T>(
    items: T[],
    { page = 1, size = 20 }: { page?: number; size?: number }
): ApiResponse<WorkspaceListPage<T>> {
    if (!Number.isSafeInteger(page) || page < 1 || !Number.isSafeInteger(size) || size < 1 || size > 100) {
        return {
            success: false,
            errorCode: 'INVALID_INPUT_VALUE',
            message: '페이지 번호와 페이지 크기를 확인해 주세요.',
            errors: null
        };
    }

    const current = Math.min(page, Math.max(1, Math.ceil(items.length / size)));
    const start = (current - 1) * size;
    return {
        success: true,
        data: { items: items.slice(start, start + size), totalCount: items.length, page: current, size }
    };
}
