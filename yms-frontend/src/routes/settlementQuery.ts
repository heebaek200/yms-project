import type { SettlementListQuery } from '../types/settlement';

/** 유효한 URL 숫자만 페이지와 제작팀 자원 식별자에 사용합니다. */
export function readSettlementId(params: URLSearchParams, key: string): number | undefined {
    const value = params.get(key);
    if (!value || !/^\d+$/.test(value)) return undefined;
    const parsed = Number(value);
    return Number.isSafeInteger(parsed) && parsed > 0 ? parsed : undefined;
}

/** URL에서 정산 목록에 필요한 조건만 읽습니다. */
export function readSettlementQuery(params: URLSearchParams): SettlementListQuery {
    const status = params.get('status');
    return {
        periodStart: params.get('periodStart') || undefined,
        periodEnd: params.get('periodEnd') || undefined,
        workerMemberId: readSettlementId(params, 'workerMemberId'),
        status: status === 'DRAFT' || status === 'CONFIRMED' || status === 'PAID' ? status : undefined,
        page: readSettlementId(params, 'page')
    };
}
