import type * as Entries from '../finance/financialEntries';
import type { FinancialEntryKind, FinanceScope, FinancialEntry, SaveFinancialEntryRequest } from '../finance/financialEntries';
import type { AnalyticsTargets, AnalyticsQuery, AnalyticsData as Metrics } from '../analytics/analytics';
import type { ProjectSummary } from '../../types/project';
import type { ApiResponse } from '../types';
import { allPages, read, result, send, workspace } from './request';

export type * from '../finance/financialEntries';
export type { AnalyticsQuery, AnalyticsTargets, AnalyticsScopeType } from '../analytics/analytics';
export type AnalyticsData = Omit<Metrics, 'contentMetrics' | 'publicationSync' | 'projects' | 'projectGroups'> & {
    projects: Omit<Metrics['projects'][number], 'contentMetrics'>[];
    projectGroups: Omit<Metrics['projectGroups'][number], 'contentMetrics'>[];
};

/** 귀속 선택지에는 비활성 채널과 보관 프로젝트까지 포함한다. */
async function targets(id: number): Promise<AnalyticsTargets> {
    const base = workspace(id);
    const [channels, projectGroups, rows] = await Promise.all([
        read<AnalyticsTargets['channels']>(base + '/channels', { activeOnly: false }),
        allPages<AnalyticsTargets['projectGroups'][number]>(base + '/project-groups'),
        allPages<ProjectSummary>(base + '/projects', { view: 'ALL' })
    ]);
    return { channels, projectGroups, projects: rows.map(row => ({
        ...row, deleted: false, archived: !!row.archivedAt
    })) };
}

export const listAnalyticsTargets: typeof import('../analytics/analytics').listAnalyticsTargets =
    id => result(() => targets(id));
export const getWorkspaceAnalytics = (id: number, _user: number, query: AnalyticsQuery) =>
    send<AnalyticsData>(workspace(id) + '/analytics', 'GET', undefined, query);
export const listFinancialTargets: typeof Entries.listFinancialTargets = id => result(async () => {
    const { channels, projectGroups, projects } = await targets(id);
    return [
        ...channels.map(row => ({ scopeType: 'CHANNEL' as const, id: row.channelId, name: row.name })),
        ...projectGroups.map(row => ({ scopeType: 'PROJECT_GROUP' as const, id: row.projectGroupId, name: row.name })),
        ...projects.map(row => ({ scopeType: 'PROJECT' as const, id: row.projectId, name: row.title }))
    ];
});

type Row = Omit<FinancialEntry, 'workspaceId' | 'kind' | 'entryId' | 'entryType'> &
    ({ expenseId: number; expenseType: string } | { revenueId: number; revenueType: string });
const path = (id: number, kind: FinancialEntryKind) => workspace(id) + (kind === 'EXPENSE' ? '/expenses' : '/revenues');
const typeKey = (kind: FinancialEntryKind) => kind === 'EXPENSE' ? 'expenseType' : 'revenueType';

/** 금액 문자열과 삭제 당시 귀속명을 유지하고 리소스별 ID와 유형만 통일한다. */
function entry(workspaceId: number, row: Row): FinancialEntry {
    return 'expenseId' in row
        ? { ...row, workspaceId, kind: 'EXPENSE', entryId: row.expenseId, entryType: row.expenseType }
        : { ...row, workspaceId, kind: 'REVENUE', entryId: row.revenueId, entryType: row.revenueType };
}

export const listFinancialEntries: typeof Entries.listFinancialEntries = (id, _user, kind, query = {}) => result(async () => {
    const { entryType, ...filters } = query;
    const page = await read<{ items: Row[]; totalCount: number; page: number; size: number }>(
        path(id, kind), { ...filters, [typeKey(kind)]: entryType });
    return { ...page, items: page.items.map(row => entry(id, row)) };
});

/** 사용자가 본 버전으로만 수정·무효화하며 충돌 시 새 버전으로 재전송하지 않는다. */
async function save(id: number, kind: FinancialEntryKind, body?: SaveFinancialEntryRequest,
    key?: number, expectedVersion?: number): Promise<ApiResponse<FinancialEntry>> {
    const url = path(id, kind) + (key === undefined ? '' : '/' + key) + (body ? '' : '/void');
    const { entryType, ...fields } = body ?? {};
    const response = await send<Row>(url, key && body ? 'PATCH' : 'POST',
        { ...fields, [typeKey(kind)]: entryType, expectedVersion });
    if (response.success) return { ...response, data: entry(id, response.data) };
    return { ...response, errors: response.errors?.map(error =>
        error.field === typeKey(kind) ? { ...error, field: 'entryType' } : error) ?? null };
}
export const createFinancialEntry: typeof Entries.createFinancialEntry = (id, _user, kind, body) => save(id, kind, body);
export const updateFinancialEntry: typeof Entries.updateFinancialEntry = (id, _user, kind, key, body, version) =>
    save(id, kind, body, key, version);
export const voidFinancialEntry: typeof Entries.voidFinancialEntry = (id, _user, kind, key, version) =>
    save(id, kind, undefined, key, version);

export const FINANCIAL_ENTRY_TYPES = {
    EXPENSE: [
        { value: 'STUDIO', label: '장소·대관' }, { value: 'EQUIPMENT', label: '장비 구매·렌탈' },
        { value: 'CAST', label: '출연료' }, { value: 'OUTSOURCING', label: '외주 제작' },
        { value: 'LICENSE', label: '음원·라이선스' }, { value: 'MATERIALS', label: '소품·재료' },
        { value: 'ADVERTISING', label: '광고 집행' }, { value: 'TRANSPORT', label: '교통비' },
        { value: 'OTHER', label: '기타 비용' }
    ],
    REVENUE: [
        { value: 'YOUTUBE_PLATFORM', label: 'YouTube 플랫폼 수익' }, { value: 'SPONSORSHIP', label: '브랜드 광고·협찬' },
        { value: 'AFFILIATE', label: '제휴 수익' }, { value: 'MERCHANDISE', label: '상품·굿즈 판매' },
        { value: 'MEMBERSHIP', label: '멤버십·후원' }, { value: 'OTHER', label: '기타 수익' }
    ]
};

export const FINANCE_SCOPE_LABELS: Record<FinanceScope, string> = {
    WORKSPACE: '제작팀', CHANNEL: '채널', PROJECT_GROUP: '프로젝트 그룹', PROJECT: '프로젝트'
};
export const FINANCE_TARGET_KEYS = { CHANNEL: 'channelId', PROJECT_GROUP: 'projectGroupId', PROJECT: 'projectId' } as const;
