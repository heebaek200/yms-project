import { loadStoredAuth } from '../../auth/authStorage';
import type { SettlementItem, SettlementListQuery, SettlementPeriod, SettlementStatus } from '../../types/settlement';
import type { ApiFailureResponse, ApiResponse } from '../types';
import { findActiveWorkspaceMemberByUserId } from '../workspaces/members';
import { repositoryContext, settlementPage, toItem, validPeriod } from './settlementReadModel';
import { readSettlement, readSettlements, type StoredSettlement } from './settlementStore';

export type MySettlement = SettlementPeriod & {
    settlementId: number; status: SettlementStatus; taskCount: number; totalAmount: string;
};
export type MySettlementDetail = MySettlement & { settlementItems: SettlementItem[] };
export type MySettlementPageData = { items: MySettlement[]; totalCount: number; page: number; size: number };

function failure(errorCode: string, message: string): ApiFailureResponse {
    return { success: false, errorCode, message, errors: null };
}

/** 요청의 사용자 식별자 대신 인증 세션과 현재 제작팀의 활성 자격을 확인합니다. */
async function recipient(workspaceId: number): Promise<ApiResponse<number>> {
    const session = loadStoredAuth();
    await new Promise(resolve => setTimeout(resolve, 240));
    const current = loadStoredAuth();
    if (!session || session.user.userId !== current?.user.userId || session.accessToken !== current.accessToken) {
        return failure('UNAUTHORIZED', '로그인이 필요합니다.');
    }
    const member = findActiveWorkspaceMemberByUserId(workspaceId, session.user.userId);
    return member?.workspaceRole === 'MEMBER' ? { success: true, data: member.workspaceMemberId }
        : failure('FORBIDDEN', '현재 제작팀의 개인 정산을 조회할 수 없습니다.');
}

/** 개인 정산 계약에 공개된 필드만 반환합니다. */
function summary({ settlementId, periodStart, periodEnd, status, totalAmount, items }: StoredSettlement): MySettlement {
    return { settlementId, periodStart, periodEnd, status, totalAmount, taskCount: items.length };
}

/** 본인 정산으로 범위를 제한한 뒤 목록과 페이지 건수를 계산합니다. */
export async function listMySettlements(workspaceId: number, query: Omit<SettlementListQuery, 'workerMemberId'>): Promise<ApiResponse<MySettlementPageData>> {
    const member = await recipient(workspaceId);
    if (!member.success) return member;
    if (!validPeriod(query, false)) return failure('INVALID_SETTLEMENT_PERIOD', '시작일과 종료일을 확인해 주세요.');
    const page = settlementPage(readSettlements(workspaceId).filter(row => row.workerMemberId === member.data), query);
    return { success: true, data: { ...page, items: page.items.map(summary) } };
}

/** 목록 조건과 독립적으로 현재 제작팀과 수신자가 모두 일치하는 상세만 반환합니다. */
export async function getMySettlement(workspaceId: number, settlementId: number): Promise<ApiResponse<MySettlementDetail>> {
    const member = await recipient(workspaceId);
    if (!member.success) return member;
    const row = readSettlement(workspaceId, settlementId);
    if (!row || row.workerMemberId !== member.data) return failure('SETTLEMENT_NOT_FOUND', '조회할 수 없는 정산입니다.');
    const context = repositoryContext(workspaceId);
    return { success: true, data: { ...summary(row), settlementItems: row.items.map(item => toItem(row, item, context)) } };
}
