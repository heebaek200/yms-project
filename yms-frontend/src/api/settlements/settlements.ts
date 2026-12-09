import { getDecimalSign, normalizeMoneyInput, sumMoney } from '../../utils/decimal';
import type {
    SettlementCandidate, SettlementDetail, SettlementDraftRequest, SettlementHeader,
    SettlementItem, SettlementListQuery, SettlementPeriod, SettlementRecalculation,
    SettlementStatus, SettlementSummary, SettlementVersionRequest
} from '../../types/settlement';
import type { ApiFailureResponse, ApiResponse } from '../types';
import { appendSettlementNotification } from '../notifications/notifications';
import { readDeletedProjectSource, readProjects } from '../projects/projectStore';
import { readStoredProjectTasks } from '../projects/projectTaskStore';
import { findActiveWorkspaceMemberByUserId, readWorkspaceMembers } from '../workspaces/members';
import { readWorkspaceTaskTypes } from '../workspaces/taskTypes';
import { discardDraft, readSettlement, readSettlements, saveSettlement, type StoredSettlement, type StoredSettlementItem } from './settlementStore';

const koreanDate = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Seoul', year: 'numeric', month: '2-digit', day: '2-digit' });
const waitForResponse = () => new Promise(resolve => setTimeout(resolve, 240));

function failure(errorCode: string, message: string): ApiFailureResponse {
    return { success: false, errorCode, message, errors: null };
}

function forbidden() {
    return failure('FORBIDDEN', '현재 제작팀의 정산을 관리할 권한이 없습니다.');
}

function noPayableTasks() {
    return failure('SETTLEMENT_NO_PAYABLE_TASKS', '이 기간에 정산할 작업이 없습니다.');
}

function taskConflict() {
    return failure('SETTLEMENT_TASK_CONFLICT', '다른 정산에 포함된 작업이 있습니다. 최신 내역을 확인해 주세요.');
}

/** 호출 시점의 저장된 멤버십으로 관리자 작업을 인가합니다. */
function settlementManager(workspaceId: number, userId: number) {
    const member = findActiveWorkspaceMemberByUserId(workspaceId, userId);
    return member?.workspaceRole === 'OWNER' || member?.workspaceRole === 'ADMIN' ? member : null;
}

/** 월별 날짜와 윤년을 검증하고 선택적 목록 범위도 같은 계약으로 처리합니다. */
function validPeriod({ periodStart, periodEnd }: Partial<SettlementPeriod>, required: boolean): boolean {
    const validDate = (value: string) => /^\d{4}-\d{2}-\d{2}$/.test(value) && value.slice(0, 4) !== '0000'
        && Number.isFinite(Date.parse(value)) && new Date(value).toISOString().slice(0, 10) === value;
    if (required && (!periodStart || !periodEnd)) return false;
    return (periodStart === undefined || validDate(periodStart)) && (periodEnd === undefined || validDate(periodEnd))
        && (!periodStart || !periodEnd || periodStart <= periodEnd);
}

function invalidPeriod() {
    return failure('INVALID_SETTLEMENT_PERIOD', '시작일과 종료일을 확인해 주세요.');
}

function repositoryContext(workspaceId: number) {
    return {
        members: new Map(readWorkspaceMembers(workspaceId).map(member => [member.workspaceMemberId, member])),
        projects: new Map(readProjects().filter(project => project.workspaceId === workspaceId).map(project => [project.projectId, project.title])),
        taskTypes: new Map(readWorkspaceTaskTypes(workspaceId).map(type => [type.taskTypeId, type.name]))
    };
}

type RepositoryContext = ReturnType<typeof repositoryContext>;

/** 현재 정산의 점유를 제외하고 기간 안에 새로 지급할 수 있는 작업을 집계합니다. */
function collectCandidates(workspaceId: number, period: SettlementPeriod, context: RepositoryContext, current?: StoredSettlement) {
    const occupied = new Set(readSettlements(workspaceId).filter(row => row.settlementId !== current?.settlementId)
        .flatMap(row => row.items.map(item => item.taskId)));
    return readStoredProjectTasks(workspaceId).filter(task => {
        if (!task.completedAt || task.status !== 'COMPLETED' || task.deletedAt || occupied.has(task.taskId)
            || !context.members.has(task.assigneeWorkspaceMemberId) || getDecimalSign(task.workerAmount) !== 1) return false;
        const finishedOn = koreanDate.format(new Date(task.completedAt));
        return finishedOn >= period.periodStart && finishedOn <= period.periodEnd;
    }).sort((left, right) => left.taskId - right.taskId);
}

type CandidateTask = ReturnType<typeof collectCandidates>[number];

/** 후보 데이터의 금액·완료 일시와 확정 화면에 필요한 출처를 함께 기록합니다. */
function toStoredItem(workspaceId: number, task: CandidateTask, context: RepositoryContext, existingId = 0): StoredSettlementItem {
    return {
        settlementItemId: existingId, taskId: task.taskId, projectId: task.projectId,
        projectTitle: context.projects.get(task.projectId) ?? readDeletedProjectSource(workspaceId, task.projectId) ?? '프로젝트',
        taskTypeId: task.taskTypeId, taskTypeName: context.taskTypes.get(task.taskTypeId) ?? '작업 종류',
        completedAt: task.completedAt!, amountSnapshot: task.workerAmount
    };
}

/** 초안에는 최신 원본 제목을 제공하고 확정 항목의 표시명은 스냅샷을 유지합니다. */
function toItem(record: StoredSettlement, item: StoredSettlementItem, context: RepositoryContext): SettlementItem {
    const { taskTypeId, ...snapshot } = item;
    const deletedTitle = readDeletedProjectSource(record.workspaceId, item.projectId);
    return {
        ...snapshot,
        projectDeleted: deletedTitle !== undefined,
        projectTitle: record.status === 'DRAFT' ? context.projects.get(item.projectId) ?? deletedTitle ?? snapshot.projectTitle : snapshot.projectTitle,
        taskTypeName: record.status === 'DRAFT' ? context.taskTypes.get(taskTypeId) ?? snapshot.taskTypeName : snapshot.taskTypeName
    };
}

function toHeader(record: StoredSettlement, context: RepositoryContext): SettlementHeader {
    const { settlementId, workerMemberId, periodStart, periodEnd, version, status, totalAmount, createdAt, confirmedAt, paidAt } = record;
    const member = context.members.get(workerMemberId);
    const memberName = (id: number | null) => id === null ? null : context.members.get(id)?.name ?? '이전 제작팀 멤버';
    return {
        settlementId, workerMemberId, periodStart, periodEnd, version, status, totalAmount,
        workerName: member?.name ?? '이전 제작팀 멤버', memberStatus: member?.status ?? 'REMOVED',
        createdAt, confirmedAt, paidAt, createdByName: memberName(record.createdBy)!,
        confirmedByName: memberName(record.confirmedBy), paidByName: memberName(record.paidBy)
    };
}

function toDetail(record: StoredSettlement, context: RepositoryContext): SettlementDetail {
    return { ...toHeader(record, context), settlementItems: record.items.map(item => toItem(record, item, context)) };
}

/** 같은 제작팀의 기간 교차 조건과 권한을 적용해 정산 목록을 조회합니다. */
export async function listWorkspaceSettlements(workspaceId: number, userId: number, query: SettlementListQuery): Promise<ApiResponse<{
    items: SettlementSummary[]; totalCount: number; page: number; size: number;
}>> {
    await waitForResponse();
    if (!settlementManager(workspaceId, userId)) return forbidden();
    if (!validPeriod(query, false)) return invalidPeriod();
    const rows = readSettlements(workspaceId).filter(record =>
        (!query.periodStart || record.periodEnd >= query.periodStart) && (!query.periodEnd || record.periodStart <= query.periodEnd)
        && (!query.workerMemberId || record.workerMemberId === query.workerMemberId) && (!query.status || record.status === query.status)
    ).sort((left, right) => right.periodEnd.localeCompare(left.periodEnd) || right.settlementId - left.settlementId);
    const size = query.size && Number.isSafeInteger(query.size) ? Math.min(Math.max(query.size, 1), 100) : 20;
    const lastPage = Math.max(1, Math.ceil(rows.length / size));
    const page = query.page && Number.isSafeInteger(query.page) ? Math.min(Math.max(query.page, 1), lastPage) : 1;
    const context = repositoryContext(workspaceId);
    return { success: true, data: {
        items: rows.slice((page - 1) * size, page * size).map(record => ({ ...toHeader(record, context), taskCount: record.items.length })),
        totalCount: rows.length, page, size
    } };
}

/** 입력 기간에 정산할 작업이 있는 제작팀 작업자만 반환합니다. */
export async function listSettlementCandidates(workspaceId: number, userId: number, period: SettlementPeriod): Promise<ApiResponse<SettlementCandidate[]>> {
    await waitForResponse();
    if (!settlementManager(workspaceId, userId)) return forbidden();
    if (!validPeriod(period, true)) return invalidPeriod();
    const context = repositoryContext(workspaceId);
    const amountsByWorker = new Map<number, string[]>();
    for (const task of collectCandidates(workspaceId, period, context)) {
        const amounts = amountsByWorker.get(task.assigneeWorkspaceMemberId) ?? [];
        amounts.push(task.workerAmount);
        amountsByWorker.set(task.assigneeWorkspaceMemberId, amounts);
    }
    const data = [...amountsByWorker].map(([workerMemberId, amounts]) => {
        const member = context.members.get(workerMemberId)!;
        return { workerMemberId, workerName: member.name, memberStatus: member.status, taskCount: amounts.length, totalAmount: sumMoney(amounts) };
    }).sort((left, right) => left.workerName.localeCompare(right.workerName, 'ko') || left.workerMemberId - right.workerMemberId);
    return { success: true, data };
}

/** 요청 제작팀과 정산 ID에 해당하는 상세만 반환합니다. */
export async function getWorkspaceSettlement(workspaceId: number, userId: number, settlementId: number): Promise<ApiResponse<SettlementDetail>> {
    await waitForResponse();
    if (!settlementManager(workspaceId, userId)) return forbidden();
    const record = readSettlement(workspaceId, settlementId);
    if (!record) return failure('SETTLEMENT_NOT_FOUND', '현재 제작팀에서 정산을 찾을 수 없습니다.');
    return { success: true, data: toDetail(record, repositoryContext(workspaceId)) };
}

/** 후보 검증부터 초안과 작업 점유 저장까지 동기 구간에서 수행합니다. */
export async function createWorkspaceSettlement(workspaceId: number, userId: number, request: SettlementDraftRequest): Promise<ApiResponse<SettlementDetail>> {
    await waitForResponse();
    const actor = settlementManager(workspaceId, userId);
    if (!actor) return forbidden();
    if (!validPeriod(request, true)) return invalidPeriod();
    const context = repositoryContext(workspaceId);
    if (!context.members.has(request.workerMemberId)) return failure('INVALID_INPUT_VALUE', '현재 제작팀의 작업자를 선택해 주세요.');
    const items = collectCandidates(workspaceId, request, context)
        .filter(task => task.assigneeWorkspaceMemberId === request.workerMemberId)
        .map(task => toStoredItem(workspaceId, task, context));
    if (!items.length) return noPayableTasks();
    const total = normalizeMoneyInput(sumMoney(items.map(item => item.amountSnapshot)));
    if (!total.success) return failure('INVALID_INPUT_VALUE', '정산 합계가 허용 범위를 초과합니다. 정산 기간을 나눠 주세요.');
    const record = saveSettlement({
        workspaceId, workerMemberId: request.workerMemberId, periodStart: request.periodStart, periodEnd: request.periodEnd,
        status: 'DRAFT', totalAmount: total.value, version: 1,
        createdBy: actor.workspaceMemberId, createdAt: new Date().toISOString(),
        confirmedBy: null, confirmedAt: null, paidBy: null, paidAt: null, items
    });
    return record ? { success: true, data: toDetail(record, context) } : taskConflict();
}

/** 상태와 버전을 반복 사용해 오래된 정산 변경이 최신 상태를 덮지 않도록 합니다. */
function checkMutation(workspaceId: number, userId: number, settlementId: number, request: SettlementVersionRequest, status: SettlementStatus) {
    const actor = settlementManager(workspaceId, userId);
    if (!actor) return forbidden();
    const record = readSettlement(workspaceId, settlementId);
    if (!record) return failure('SETTLEMENT_NOT_FOUND', '현재 제작팀에서 정산을 찾을 수 없습니다.');
    if (record.status !== status) return status === 'DRAFT'
        ? failure('SETTLEMENT_NOT_DRAFT', '초안 상태의 정산에서만 할 수 있습니다.')
        : failure('SETTLEMENT_NOT_CONFIRMED', '확정된 정산만 지급 완료로 기록할 수 있습니다.');
    if (!Number.isSafeInteger(request?.expectedVersion) || request.expectedVersion < 1) {
        return failure('INVALID_INPUT_VALUE', '검토한 정산 버전이 필요합니다.');
    }
    if (record.version !== request.expectedVersion) {
        return failure('SETTLEMENT_VERSION_CONFLICT', '다른 사용자가 먼저 변경했습니다. 최신 정산을 확인해 주세요.');
    }
    return { record, actor };
}

/** 현재 작업을 읽되 자신의 점유는 유지할 수 있도록 기존 항목 ID를 재사용합니다. */
function calculateItems(record: StoredSettlement, context: RepositoryContext): StoredSettlementItem[] {
    const existingIds = new Map(record.items.map(item => [item.taskId, item.settlementItemId]));
    return collectCandidates(record.workspaceId, record, context, record)
        .filter(task => task.assigneeWorkspaceMemberId === record.workerMemberId)
        .map(task => toStoredItem(record.workspaceId, task, context, existingIds.get(task.taskId)));
}

/** 초안을 원자적으로 다시 계산하고 작업별 변경과 이전 합계를 반환합니다. */
export async function recalculateWorkspaceSettlement(workspaceId: number, userId: number, settlementId: number, request: SettlementVersionRequest): Promise<ApiResponse<SettlementRecalculation>> {
    await waitForResponse();
    const checked = checkMutation(workspaceId, userId, settlementId, request, 'DRAFT');
    if ('success' in checked) return checked;
    const { record } = checked;
    const context = repositoryContext(workspaceId);
    const items = calculateItems(record, context);
    const total = normalizeMoneyInput(sumMoney(items.map(item => item.amountSnapshot)));
    if (!total.success) return failure('INVALID_INPUT_VALUE', '정산 합계가 허용 범위를 초과합니다. 정산 기간을 나눠 주세요.');
    const updated = saveSettlement({ ...record, items, version: record.version + 1, totalAmount: total.value });
    if (!updated) return taskConflict();
    const previous = new Map(record.items.map(item => [item.taskId, item]));
    const current = new Map(updated.items.map(item => [item.taskId, item]));
    return { success: true, data: {
        settlement: toDetail(updated, context), previousTotalAmount: record.totalAmount,
        addedItems: updated.items.filter(item => !previous.has(item.taskId)).map(item => toItem(updated, item, context)),
        removedItems: record.items.filter(item => !current.has(item.taskId)).map(item => toItem(record, item, context)),
        amountChanges: updated.items.flatMap(item => {
            const old = previous.get(item.taskId);
            return old && old.amountSnapshot !== item.amountSnapshot
                ? [{ taskId: item.taskId, previousAmount: old.amountSnapshot, currentAmount: item.amountSnapshot }] : [];
        })
    } };
}

/** 초안 삭제와 작업 점유 해제를 함께 처리합니다. */
export async function deleteWorkspaceSettlementDraft(workspaceId: number, userId: number, settlementId: number, request: SettlementVersionRequest): Promise<ApiResponse<{ settlementId: number }>> {
    await waitForResponse();
    const checked = checkMutation(workspaceId, userId, settlementId, request, 'DRAFT');
    if ('success' in checked) return checked;
    discardDraft(checked.record);
    return { success: true, data: { settlementId } };
}

/** 정산 상태 변경을 지급 대상 본인에게 알립니다. */
function notifyWorker(record: StoredSettlement, context: RepositoryContext, senderName: string, timestamp: string) {
    const recipient = context.members.get(record.workerMemberId);
    if (!recipient) return;
    appendSettlementNotification({
        recipientUserId: recipient.userId, workspaceId: record.workspaceId, settlementId: record.settlementId,
        senderName, timestamp, messageSummary: record.status === 'PAID' ? '정산이 지급 완료 상태로 변경되었습니다.' : '정산이 확정되었습니다.'
    });
}

/** 가장 최근 후보 전체와 초안을 비교하고 확정 기록이 작업 잠금의 근거가 되게 합니다. */
export async function confirmWorkspaceSettlement(workspaceId: number, userId: number, settlementId: number, request: SettlementVersionRequest): Promise<ApiResponse<SettlementDetail>> {
    await waitForResponse();
    const checked = checkMutation(workspaceId, userId, settlementId, request, 'DRAFT');
    if ('success' in checked) return checked;
    const { record, actor } = checked;
    const context = repositoryContext(workspaceId);
    const items = calculateItems(record, context);
    const previous = new Map(record.items.map(item => [item.taskId, item]));
    if (items.length !== record.items.length || items.some(item => {
        const reviewed = previous.get(item.taskId);
        return reviewed?.completedAt !== item.completedAt || reviewed.amountSnapshot !== item.amountSnapshot;
    })) return failure('SETTLEMENT_RECALCULATION_REQUIRED', '지급 대상 작업 또는 금액이 바뀌었습니다. 재계산 후 확인해 주세요.');
    if (!items.length) return noPayableTasks();

    const confirmedAt = new Date().toISOString();
    const updated = saveSettlement({ ...record, items, status: 'CONFIRMED', version: record.version + 1, confirmedBy: actor.workspaceMemberId, confirmedAt });
    if (!updated) return taskConflict();
    notifyWorker(updated, context, actor.name, confirmedAt);
    return { success: true, data: toDetail(updated, context) };
}

/** 은행 이체와 별개로, 실제 지급을 마친 정산의 상태와 처리 시각만 기록합니다. */
export async function markWorkspaceSettlementPaid(workspaceId: number, userId: number, settlementId: number, request: SettlementVersionRequest): Promise<ApiResponse<SettlementDetail>> {
    await waitForResponse();
    const checked = checkMutation(workspaceId, userId, settlementId, request, 'CONFIRMED');
    if ('success' in checked) return checked;
    const { record, actor } = checked;
    const paidAt = new Date().toISOString();
    const updated = saveSettlement({ ...record, status: 'PAID', version: record.version + 1, paidBy: actor.workspaceMemberId, paidAt });
    if (!updated) return taskConflict();
    const context = repositoryContext(workspaceId);
    notifyWorker(updated, context, actor.name, paidAt);
    return { success: true, data: toDetail(updated, context) };
}
