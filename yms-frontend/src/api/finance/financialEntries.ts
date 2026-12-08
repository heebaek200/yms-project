import type { ApiFailureResponse, ApiFieldError, ApiResponse } from '../types';
import { readProjectGroup, readProjectGroups } from '../projectGroups/projectGroupStore';
import { readDeletedProjectSource, readProject, readProjects } from '../projects/projectStore';
import { findWorkspaceChannel, getWorkspaceChannels } from '../workspaces/channels';
import { findActiveWorkspaceMemberByUserId } from '../workspaces/members';
import { normalizeMoneyInput } from '../../utils/decimal';
import { readFinancialEntries, writeFinancialEntry, type FinancialEntryKind, type FinanceScope, type FinanceTarget, type StoredFinancialEntry } from './financialStore';

export type { FinancialEntryKind, FinanceScope } from './financialStore';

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
const targetKeys = Object.values(FINANCE_TARGET_KEYS);

/**
 * 화면과 공통 Mock의 비용·수익 입력 모델입니다.
 * REST 연동 시 이 API 모듈이 조회·저장 요청의 entryType을 expenseType 또는 revenueType으로 변환하고,
 * REST 응답의 유형과 expenseId 또는 revenueId를 entryType과 entryId로 정규화합니다.
 * 수정·무효 요청의 경로 식별자는 kind에 해당하는 리소스의 entryId를 사용합니다.
 */
export type SaveFinancialEntryRequest = FinanceTarget & {
    entryType: string;
    amount: string;
    occurredOn: string;
    memo?: string | null;
};
export type FinancialEntry = StoredFinancialEntry & { targetName: string; targetDeleted: boolean };
export type FinanceQuery = Partial<FinanceTarget> & {
    entryType?: string;
    startDate?: string;
    endDate?: string;
    status?: 'ACTIVE' | 'VOIDED' | 'ALL';
    page?: number;
    size?: number;
};
export type FinanceTargetOption = { scopeType: Exclude<FinanceScope, 'WORKSPACE'>; id: number; name: string; deleted?: boolean };

const unavailable = () => fail('FINANCIAL_ENTRY_NOT_FOUND', '현재 제작팀에서 비용·수익 항목을 찾을 수 없습니다.');

/** 공통 재무 API 오류를 클라이언트 폼에 연결합니다. */
function fail(errorCode: string, message: string, errors: ApiFieldError[] | null = null): ApiFailureResponse {
    return { success: false, errorCode, message, errors };
}

/** 요청한 사용자의 실제 제작팀 멤버십에서 재무 권한을 확인합니다. */
function financeMember(workspaceId: number, userId: number) {
    const member = findActiveWorkspaceMemberByUserId(workspaceId, userId);
    return member && (member.workspaceRole === 'OWNER' || member.workspaceRole === 'ADMIN') ? member : null;
}

const forbidden = () => fail('FORBIDDEN', '현재 제작팀의 비용·수익을 관리할 권한이 없습니다.');
const waitForResponse = () => new Promise(resolve => setTimeout(resolve, 240));

/** 날짜 필드에는 실제 달력에 존재하는 ISO 날짜만 받습니다. */
function isDate(value: string): boolean {
    if (!/^\d{4}-\d{2}-\d{2}$/.test(value) || value.startsWith('0000')) return false;
    const date = new Date(value + 'T00:00:00Z');
    return Number.isFinite(date.getTime()) && date.toISOString().slice(0, 10) === value;
}

/** 항목의 직접 출처를 해석하며 삭제 프로젝트의 출처는 별도로 보존합니다. */
function resolveTarget(workspaceId: number, target: FinanceTarget) {
    switch (target.scopeType) {
        case 'WORKSPACE':
            return { targetName: '제작팀', targetDeleted: false };
        case 'CHANNEL': {
            const channel = target.channelId && findWorkspaceChannel(workspaceId, target.channelId);
            return channel ? { targetName: channel.name, targetDeleted: false } : null;
        }
        case 'PROJECT_GROUP': {
            const group = target.projectGroupId && readProjectGroup(workspaceId, target.projectGroupId);
            return group ? { targetName: group.name, targetDeleted: false } : null;
        }
        case 'PROJECT': {
            if (!target.projectId) return null;
            const project = readProject(workspaceId, target.projectId);
            if (project) return { targetName: project.title, targetDeleted: false };
            const title = readDeletedProjectSource(workspaceId, target.projectId);
            return title ? { targetName: `삭제된 프로젝트 · ${title}`, targetDeleted: true } : null;
        }
    }
}

function toEntry(entry: StoredFinancialEntry): FinancialEntry {
    return { ...entry, ...(resolveTarget(entry.workspaceId, entry) ?? { targetName: '귀속 대상 확인 불가', targetDeleted: false }) };
}

/** 네 가지 귀속 옵션 중 하나만 저장하고 필수 금액·유형·발생일을 검증합니다. */
function validate(workspaceId: number, kind: FinancialEntryKind, request: SaveFinancialEntryRequest) {
    const errors: ApiFieldError[] = [];
    const { scopeType, channelId = null, projectGroupId = null, projectId = null } = request;
    const target = { scopeType, channelId, projectGroupId, projectId };
    const key = scopeType === 'WORKSPACE' ? null : FINANCE_TARGET_KEYS[scopeType];
    const validTarget = scopeType === 'WORKSPACE'
        ? targetKeys.every(field => target[field] === null)
        : !!key && targetKeys.every(field => field === key
            ? Number.isSafeInteger(target[field]) && (target[field] ?? 0) > 0
            : target[field] === null);
    const resolved = validTarget ? resolveTarget(workspaceId, target) : null;
    if (!resolved || resolved.targetDeleted) errors.push({ field: 'target', value: null, reason: '현재 제작팀의 귀속 대상을 선택해 주세요.' });
    if (!FINANCIAL_ENTRY_TYPES[kind].some(type => type.value === request.entryType)) {
        errors.push({ field: 'entryType', value: request.entryType, reason: '항목 유형을 선택해 주세요.' });
    }
    const amount = normalizeMoneyInput(request.amount);
    if (!amount.success) errors.push({ field: 'amount', value: request.amount, reason: amount.message });
    if (!isDate(request.occurredOn)) errors.push({ field: 'occurredOn', value: request.occurredOn, reason: '유효한 날짜를 입력해 주세요.' });
    const memo = request.memo?.trim() || null;
    if (memo && memo.length > 500) errors.push({ field: 'memo', value: memo, reason: '메모는 500자 이하로 입력해 주세요.' });
    return { errors, entry: { ...target, entryType: request.entryType, amount: amount.success ? amount.value : '', occurredOn: request.occurredOn, memo } };
}

/** 현재 제작팀의 선택 가능한 대상과 직접 귀속 이력이 있는 삭제 프로젝트를 제공합니다. */
export async function listFinancialTargets(workspaceId: number, userId: number): Promise<ApiResponse<FinanceTargetOption[]>> {
    const member = financeMember(workspaceId, userId);
    if (!member) return forbidden();
    const channels = await getWorkspaceChannels(workspaceId, member, { activeOnly: false });
    if (!financeMember(workspaceId, userId)) return forbidden();
    if (!channels.success) return channels;
    const groupLabels = { COMPLETED: '완료', CANCELLED: '취소' } as const;
    const options: FinanceTargetOption[] = [
        ...channels.data.map(channel => ({ scopeType: 'CHANNEL' as const, id: channel.channelId, name: channel.active ? channel.name : `${channel.name} (비활성)` })),
        ...readProjectGroups().filter(group => group.workspaceId === workspaceId).map(group => ({
            scopeType: 'PROJECT_GROUP' as const, id: group.projectGroupId,
            name: group.status === 'COMPLETED' || group.status === 'CANCELLED' ? `${group.name} (${groupLabels[group.status]})` : group.name
        })),
        ...readProjects().filter(project => project.workspaceId === workspaceId).map(project => ({
            scopeType: 'PROJECT' as const, id: project.projectId, name: project.archivedAt ? `${project.title} (보관)` : project.title
        }))
    ];
    const projectIds = new Set(readFinancialEntries(workspaceId).flatMap(entry => entry.projectId == null ? [] : [entry.projectId]));
    for (const projectId of projectIds) {
        const title = readDeletedProjectSource(workspaceId, projectId);
        if (title) options.push({ scopeType: 'PROJECT', id: projectId, name: `삭제된 프로젝트 · ${title}`, deleted: true });
    }
    return { success: true, data: options };
}

/** 실제 비용·수익을 직접 귀속 기준으로 필터링하고 유효한 페이지를 반환합니다. */
export async function listFinancialEntries(workspaceId: number, userId: number, kind: FinancialEntryKind, query: FinanceQuery = {}): Promise<ApiResponse<{
    items: FinancialEntry[]; totalCount: number; page: number; size: number;
}>> {
    await waitForResponse();
    if (!financeMember(workspaceId, userId)) return forbidden();
    if ((query.startDate && !isDate(query.startDate)) || (query.endDate && !isDate(query.endDate))
        || (query.startDate && query.endDate && query.startDate > query.endDate)) {
        return fail('INVALID_INPUT_VALUE', '조회 기간을 다시 확인해 주세요.');
    }
    const rows = readFinancialEntries(workspaceId).filter(entry =>
        entry.kind === kind
        && (!query.scopeType || entry.scopeType === query.scopeType)
        && targetKeys.every(field => query[field] == null || entry[field] === query[field])
        && (!query.entryType || entry.entryType === query.entryType)
        && (!query.startDate || entry.occurredOn >= query.startDate)
        && (!query.endDate || entry.occurredOn <= query.endDate)
        && (query.status === 'ALL' || entry.status === (query.status ?? 'ACTIVE'))
    ).sort((a, b) => b.occurredOn.localeCompare(a.occurredOn) || b.entryId - a.entryId);
    const size = Number.isSafeInteger(query.size) ? Math.min(100, Math.max(1, query.size!)) : 20;
    const requestPage = Number.isSafeInteger(query.page) ? Math.max(1, query.page!) : 1;
    const page = Math.min(requestPage, Math.max(1, Math.ceil(rows.length / size)));
    return { success: true, data: { items: rows.slice((page - 1) * size, page * size).map(toEntry), totalCount: rows.length, page, size } };
}

/** 한 제작팀에서 새 실제 비용 또는 수익을 등록합니다. */
export async function createFinancialEntry(workspaceId: number, userId: number, kind: FinancialEntryKind, request: SaveFinancialEntryRequest): Promise<ApiResponse<FinancialEntry>> {
    await waitForResponse();
    if (!financeMember(workspaceId, userId)) return forbidden();
    const result = validate(workspaceId, kind, request);
    if (result.errors.length) return fail('INVALID_INPUT_VALUE', '입력값을 다시 확인해 주세요.', result.errors);
    return { success: true, message: '항목을 등록했습니다.', data: toEntry(writeFinancialEntry({ ...result.entry, workspaceId, kind, status: 'ACTIVE' })) };
}

/** 활성 항목의 변경 내용을 저장합니다. 그룹 상세의 요청은 기존 그룹에 한정합니다. */
export async function updateFinancialEntry(workspaceId: number, userId: number, kind: FinancialEntryKind, entryId: number, request: SaveFinancialEntryRequest, fixedGroupId?: number): Promise<ApiResponse<FinancialEntry>> {
    await waitForResponse();
    if (!financeMember(workspaceId, userId)) return forbidden();
    const current = readFinancialEntries(workspaceId).find(entry => entry.entryId === entryId && entry.kind === kind);
    if (!current || (fixedGroupId !== undefined && (current.projectGroupId !== fixedGroupId || request.projectGroupId !== fixedGroupId))) return unavailable();
    if (current.status === 'VOIDED' || resolveTarget(workspaceId, current)?.targetDeleted) {
        return fail('INVALID_RESOURCE_STATE', '이 비용·수익 항목은 수정할 수 없습니다.');
    }
    const result = validate(workspaceId, kind, request);
    if (result.errors.length) return fail('INVALID_INPUT_VALUE', '입력값을 다시 확인해 주세요.', result.errors);
    return { success: true, message: '항목을 수정했습니다.', data: toEntry(writeFinancialEntry({ ...current, ...result.entry })) };
}

/** 활성 항목을 무효 처리해 감사용 목록에 유지합니다. */
export async function voidFinancialEntry(workspaceId: number, userId: number, kind: FinancialEntryKind, entryId: number, fixedGroupId?: number): Promise<ApiResponse<FinancialEntry>> {
    await waitForResponse();
    if (!financeMember(workspaceId, userId)) return forbidden();
    const current = readFinancialEntries(workspaceId).find(entry => entry.entryId === entryId && entry.kind === kind);
    if (!current || (fixedGroupId !== undefined && current.projectGroupId !== fixedGroupId)) return unavailable();
    if (current.status !== 'ACTIVE') return fail('INVALID_RESOURCE_STATE', '이미 무효 처리된 항목입니다.');
    return { success: true, message: '항목을 무효 처리했습니다.', data: toEntry(writeFinancialEntry({ ...current, status: 'VOIDED' })) };
}
