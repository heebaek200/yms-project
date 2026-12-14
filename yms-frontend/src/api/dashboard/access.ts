import type { ApiResponse } from '../types';
import { findActiveWorkspaceMemberByUserId } from '../workspaces/members';
import type { DashboardRequestContext } from './types';

/**
 * 대시보드 Mock 응답 직전에 현재 멤버십을 검증합니다.
 * 화면에 남은 역할이 바뀌었더라도 요약·일정·운영 현황이 이전 조회 범위를 사용하지 않게 합니다.
 */
export function resolveDashboardAccess(
    workspaceId: number,
    userId: number
): ApiResponse<DashboardRequestContext> {
    if (!Number.isSafeInteger(userId) || userId <= 0) {
        return {
            success: false,
            errorCode: 'UNAUTHORIZED_SESSION',
            message: '로그인 정보가 만료되었습니다. 다시 로그인해 주세요.',
            errors: null
        };
    }

    if (!Number.isSafeInteger(workspaceId) || workspaceId <= 0) {
        return {
            success: false,
            errorCode: 'INVALID_INPUT_VALUE',
            message: '입력값 검증에 실패했습니다.',
            errors: null
        };
    }

    const member = findActiveWorkspaceMemberByUserId(workspaceId, userId);
    if (!member) {
        return {
            success: false,
            errorCode: 'FORBIDDEN_WORKSPACE_ACCESS',
            message: '현재 제작팀에 접근할 권한이 없습니다.',
            errors: null
        };
    }

    return { success: true, data: { userId, workspaceRole: member.workspaceRole } };
}
