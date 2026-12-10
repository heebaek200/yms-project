import type { SettlementItem, SettlementPeriod, SettlementStatus } from '../../types/settlement';

export type StoredSettlementItem = Omit<SettlementItem, 'projectDeleted'> & { taskTypeId: number };
export type StoredSettlement = SettlementPeriod & {
    settlementId: number;
    workspaceId: number;
    workerMemberId: number;
    status: SettlementStatus;
    totalAmount: string;
    version: number;
    createdBy: number;
    createdAt: string;
    confirmedBy: number | null;
    confirmedAt: string | null;
    paidBy: number | null;
    paidAt: string | null;
    items: StoredSettlementItem[];
};

const settlements = new Map<number, StoredSettlement>([[41, {
    settlementId: 41, workspaceId: 1, workerMemberId: 104,
    periodStart: '2026-09-01', periodEnd: '2026-09-30',
    status: 'CONFIRMED', totalAmount: '100000.00', version: 2,
    createdBy: 101, createdAt: '2026-09-30T10:00:00+09:00',
    confirmedBy: 101, confirmedAt: '2026-09-30T10:30:00+09:00',
    paidBy: null, paidAt: null,
    items: [{
        settlementItemId: 1, taskId: 111, projectId: 12, projectTitle: '카메라 Shorts #1',
        taskTypeName: '가편집', taskTypeId: 1, completedAt: '2026-09-29T18:00:00+09:00', amountSnapshot: '100000.00'
    }]
}]]);
let nextSettlementId = 42;
let nextItemId = 2;

/** 작업 저장소와 공유하는 확정 잠금 판정입니다. 지급 완료 뒤에도 잠금을 유지합니다. */
export function isTaskSettled(workspaceId: number, taskId: number): boolean {
    return [...settlements.values()].some(settlement => settlement.workspaceId === workspaceId
        && settlement.status !== 'DRAFT' && settlement.items.some(item => item.taskId === taskId));
}

/** 같은 제작팀에 속한 정산과 작업 점유를 조회합니다. */
export function readSettlements(workspaceId: number): StoredSettlement[] {
    return [...settlements.values()].filter(settlement => settlement.workspaceId === workspaceId);
}

/** 한 제작팀 경계 안에서 정산 ID를 확인합니다. */
export function readSettlement(workspaceId: number, settlementId: number): StoredSettlement | undefined {
    const settlement = settlements.get(settlementId);
    return settlement?.workspaceId === workspaceId ? settlement : undefined;
}

/** 검증된 헤더와 항목을 한 번에 저장하고, 다른 정산에 점유된 작업은 커밋 전에 거부합니다. */
export function saveSettlement(record: Omit<StoredSettlement, 'settlementId'> & { settlementId?: number }): StoredSettlement | null {
    const taskIds = new Set(record.items.map(item => item.taskId));
    if (taskIds.size !== record.items.length || readSettlements(record.workspaceId).some(settlement =>
        settlement.settlementId !== record.settlementId && settlement.items.some(item => taskIds.has(item.taskId))
    )) return null;

    const saved = {
        ...record,
        settlementId: record.settlementId ?? nextSettlementId++,
        items: record.items.map(item => ({ ...item, settlementItemId: item.settlementItemId || nextItemId++ }))
    };
    settlements.set(saved.settlementId, saved);
    return saved;
}

/** 초안 헤더와 항목을 함께 제거해 작업 점유를 해제합니다. */
export function discardDraft(record: StoredSettlement) {
    if (record.status === 'DRAFT') settlements.delete(record.settlementId);
}
