import type { SettlementItem, SettlementListQuery, SettlementPeriod } from '../../types/settlement';
import { readDeletedProjectSource, readProjects } from '../projects/projectStore';
import { readWorkspaceMembers } from '../workspaces/members';
import { readWorkspaceTaskTypes } from '../workspaces/taskTypes';
import type { StoredSettlement, StoredSettlementItem } from './settlementStore';

/** 월별 날짜와 윤년을 검증하고 선택적 목록 범위도 같은 계약으로 처리합니다. */
export function validPeriod({ periodStart, periodEnd }: Partial<SettlementPeriod>, required: boolean): boolean {
    const validDate = (value: string) => /^\d{4}-\d{2}-\d{2}$/.test(value) && value.slice(0, 4) !== '0000'
        && Number.isFinite(Date.parse(value)) && new Date(value).toISOString().slice(0, 10) === value;
    if (required && (!periodStart || !periodEnd)) return false;
    return (periodStart === undefined || validDate(periodStart)) && (periodEnd === undefined || validDate(periodEnd))
        && (!periodStart || !periodEnd || periodStart <= periodEnd);
}

/** 정산 항목을 표시할 때 필요한 제작팀의 원본 이름을 한 번에 조회합니다. */
export function repositoryContext(workspaceId: number) {
    return {
        members: new Map(readWorkspaceMembers(workspaceId).map(member => [member.workspaceMemberId, member])),
        projects: new Map(readProjects().filter(project => project.workspaceId === workspaceId).map(project => [project.projectId, project.title])),
        taskTypes: new Map(readWorkspaceTaskTypes(workspaceId).map(type => [type.taskTypeId, type.name]))
    };
}

export type RepositoryContext = ReturnType<typeof repositoryContext>;

/** 초안에는 최신 원본 제목을 제공하고 확정 항목의 표시명은 스냅샷을 유지합니다. */
export function toItem(record: StoredSettlement, item: StoredSettlementItem, context: RepositoryContext): SettlementItem {
    const { taskTypeId, ...snapshot } = item;
    const deletedTitle = readDeletedProjectSource(record.workspaceId, item.projectId);
    return {
        ...snapshot,
        projectDeleted: deletedTitle !== undefined,
        projectTitle: record.status === 'DRAFT' ? context.projects.get(item.projectId) ?? deletedTitle ?? snapshot.projectTitle : snapshot.projectTitle,
        taskTypeName: record.status === 'DRAFT' ? context.taskTypes.get(taskTypeId) ?? snapshot.taskTypeName : snapshot.taskTypeName
    };
}

/** 권한 검사를 마친 정산만 필터링하고 정렬해 한 페이지를 반환합니다. */
export function settlementPage(records: StoredSettlement[], query: Omit<SettlementListQuery, 'workerMemberId'>) {
    const rows = records.filter(record =>
        (!query.periodStart || record.periodEnd >= query.periodStart) && (!query.periodEnd || record.periodStart <= query.periodEnd)
        && (!query.status || record.status === query.status)
    ).sort((left, right) => right.periodEnd.localeCompare(left.periodEnd) || right.settlementId - left.settlementId);
    const size = query.size && Number.isSafeInteger(query.size) ? Math.min(Math.max(query.size, 1), 100) : 20;
    const lastPage = Math.max(1, Math.ceil(rows.length / size));
    const page = query.page && Number.isSafeInteger(query.page) ? Math.min(Math.max(query.page, 1), lastPage) : 1;
    return { items: rows.slice((page - 1) * size, page * size), totalCount: rows.length, page, size };
}
