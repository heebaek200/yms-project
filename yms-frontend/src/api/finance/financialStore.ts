import type { ProjectGroupFinancialEntry } from '../../types/projectGroup';
import { sumMoney } from '../../utils/decimal';

export type FinancialEntryKind = 'EXPENSE' | 'REVENUE';
export type FinanceScope = 'WORKSPACE' | 'CHANNEL' | 'PROJECT_GROUP' | 'PROJECT';
export type FinanceTarget = {
    scopeType: FinanceScope;
    channelId?: number | null;
    projectGroupId?: number | null;
    projectId?: number | null;
};
export type StoredFinancialEntry = ProjectGroupFinancialEntry & FinanceTarget & {
    workspaceId: number;
    kind: FinancialEntryKind;
};

/** 기존 그룹과 프로젝트의 직접 귀속 금액을 항목 단위로 초기화합니다. */
const entries = ([
    { entryId: 101, kind: 'EXPENSE', scopeType: 'PROJECT_GROUP', projectGroupId: 1, entryType: 'EQUIPMENT', amount: '500000.00', occurredOn: '2026-09-02', memo: '공통 촬영 장비' },
    { entryId: 201, kind: 'REVENUE', scopeType: 'PROJECT_GROUP', projectGroupId: 1, entryType: 'SPONSORSHIP', amount: '10000000.00', occurredOn: '2026-09-01', memo: '브랜드 협찬 확정 금액' },
    { entryId: 202, kind: 'REVENUE', scopeType: 'PROJECT_GROUP', projectGroupId: 3, entryType: 'OTHER', amount: '2200000.00', occurredOn: '2026-05-10', memo: '라이브 행사 정산금' },
    { entryId: 203, kind: 'EXPENSE', scopeType: 'PROJECT', projectId: 11, entryType: 'STUDIO', amount: '300000.00', occurredOn: '2026-09-15', memo: '촬영 대관' },
    { entryId: 204, kind: 'REVENUE', scopeType: 'PROJECT', projectId: 11, entryType: 'AFFILIATE', amount: '450000.00', occurredOn: '2026-10-19', memo: '제휴 수익' },
    { entryId: 205, kind: 'EXPENSE', scopeType: 'PROJECT', projectId: 12, entryType: 'EQUIPMENT', amount: '100000.00', occurredOn: '2026-09-28', memo: null },
    { entryId: 206, kind: 'REVENUE', scopeType: 'PROJECT', projectId: 12, entryType: 'AFFILIATE', amount: '150000.00', occurredOn: '2026-10-12', memo: null },
    { entryId: 207, kind: 'EXPENSE', scopeType: 'PROJECT', projectId: 14, entryType: 'OUTSOURCING', amount: '180000.00', occurredOn: '2026-10-17', memo: null },
    { entryId: 208, kind: 'EXPENSE', scopeType: 'WORKSPACE', entryType: 'LICENSE', amount: '33000.00', occurredOn: '2026-10-01', memo: '제작팀 공용 편집 도구' },
    { entryId: 209, kind: 'REVENUE', scopeType: 'CHANNEL', channelId: 1, entryType: 'YOUTUBE_PLATFORM', amount: '183000.00', occurredOn: '2026-10-21', memo: '9월 플랫폼 확정 수익' }
] satisfies Omit<StoredFinancialEntry, 'workspaceId' | 'status'>[]).map((entry): StoredFinancialEntry => ({
    channelId: null, projectGroupId: null, projectId: null,
    ...entry, workspaceId: 1, status: 'ACTIVE'
}));
let nextEntryId = 301;

/** 해당 제작팀의 항목을 복사해 조회와 집계에 사용합니다. */
export function readFinancialEntries(workspaceId: number) {
    return entries.filter(entry => entry.workspaceId === workspaceId).map(entry => ({ ...entry }));
}

/** Project와 삭제 이력의 직접 금액을 현재 유효 항목에서 계산합니다. */
export function readProjectDirectAmounts(workspaceId: number, projectId: number) {
    const active = entries.filter(entry => entry.workspaceId === workspaceId && entry.projectId === projectId && entry.status === 'ACTIVE');
    return {
        directExpenseAmount: sumMoney(active.filter(entry => entry.kind === 'EXPENSE').map(entry => entry.amount)),
        directRevenueAmount: sumMoney(active.filter(entry => entry.kind === 'REVENUE').map(entry => entry.amount))
    };
}

/** 새 ID를 발급하거나 기존 항목을 한 번에 교체합니다. */
export function writeFinancialEntry(entry: Omit<StoredFinancialEntry, 'entryId'> & { entryId?: number }): StoredFinancialEntry {
    const saved = { ...entry, entryId: entry.entryId ?? nextEntryId++ };
    const index = entries.findIndex(item => item.entryId === saved.entryId);
    if (index < 0) entries.push(saved);
    else entries[index] = saved;
    return { ...saved };
}
