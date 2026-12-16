import type {
    ProjectGroupFinancialEntry,
    ProjectGroupProject,
    ProjectGroupStatus
} from '../../types/projectGroup';
import { findSyncedProject, readGroupAssignments, readProjects, setProjectGroup, type ProjectIdentity } from '../projects/projectStore';
import { readFinancialEntries } from '../finance/financialStore';

export type StoredProjectGroup = {
    projectGroupId: number;
    workspaceId: number;
    name: string;
    description: string | null;
    startDate: string | null;
    endDate: string | null;
    status: ProjectGroupStatus;
    createdAt: string;
    directExpenses: ProjectGroupFinancialEntry[];
    directRevenues: ProjectGroupFinancialEntry[];
};

let nextProjectGroupId = 31;

// ProjectGroup CRUD와 공통 재무 Mock이 같은 데이터를 사용하도록 저장소를 한곳에서 관리합니다.
type ProjectGroupRecord = Omit<StoredProjectGroup, 'directExpenses' | 'directRevenues'>;
let projectGroups: ProjectGroupRecord[] = [
    {
        projectGroupId: 1,
        workspaceId: 1,
        name: '신제품 카메라 협찬',
        description: '롱폼 리뷰와 쇼츠 후속 콘텐츠를 함께 분석합니다.',
        startDate: '2026-09-01',
        endDate: '2026-10-15',
        status: 'ACTIVE',
        createdAt: '2026-08-25T09:00:00+09:00'
    },
    {
        projectGroupId: 2,
        workspaceId: 1,
        name: '가을 굿즈 소개',
        description: '굿즈 공개 전후 영상 제작 묶음입니다.',
        startDate: '2026-10-20',
        endDate: null,
        status: 'PLANNING',
        createdAt: '2026-10-02T11:30:00+09:00'
    },
    {
        projectGroupId: 3,
        workspaceId: 1,
        name: '봄 라이브 하이라이트',
        description: '상반기 라이브 클립 제작 결과입니다.',
        startDate: '2026-03-01',
        endDate: '2026-04-30',
        status: 'COMPLETED',
        createdAt: '2026-02-10T14:00:00+09:00'
    }
];

/** Mock 호출부가 저장소 원본 배열을 직접 바꾸지 않도록 ProjectGroup을 깊게 복사합니다. */
function cloneProjectGroup(group: ProjectGroupRecord): StoredProjectGroup {
    const toGroupEntry = ({ entryId, entryType, amount, occurredOn, memo, status }: ProjectGroupFinancialEntry) => ({
        entryId, entryType, amount, occurredOn, memo, status
    });
    const entries = readFinancialEntries(group.workspaceId).filter(entry => entry.scopeType === 'PROJECT_GROUP' && entry.projectGroupId === group.projectGroupId);
    return {
        ...group,
        directExpenses: entries.filter(entry => entry.kind === 'EXPENSE').map(toGroupEntry),
        directRevenues: entries.filter(entry => entry.kind === 'REVENUE').map(toGroupEntry)
    };
}

/** 현재 저장된 ProjectGroup 전체를 복사해 조회 API의 필터 입력으로 제공합니다. */
export function readProjectGroups(): StoredProjectGroup[] {
    return projectGroups.map(cloneProjectGroup);
}

/** ID와 Workspace가 모두 일치하는 ProjectGroup을 복사해 반환합니다. */
export function readProjectGroup(
    workspaceId: number,
    projectGroupId: number
): StoredProjectGroup | null {
    const group = projectGroups.find(item => (
        item.workspaceId === workspaceId
        && item.projectGroupId === projectGroupId
    ));

    return group ? cloneProjectGroup(group) : null;
}

/** 현재 ProjectGroup에 연결된 Project를 복사해 재무 집계와 상세 표시에 사용합니다. */
export function readProjectsByGroup(
    projectGroupId: number
): ProjectGroupProject[] {
    return readProjects()
        .filter(project => project.projectGroupId === projectGroupId)
        .map(project => ({
            projectId: project.projectId,
            title: project.title,
            channelName: project.channelName,
            status: project.status,
            projectGroupId: project.projectGroupId,
            workerAmount: project.workerAmount,
            directExpenseAmount: project.directExpenseAmount,
            directRevenueAmount: project.directRevenueAmount
        }));
}

/** 현재 Workspace에서 아직 ProjectGroup에 속하지 않은 Project만 연결 선택 목록으로 반환합니다. */
export function readUngroupedProjects(
    workspaceId: number
): ProjectGroupProject[] {
    return readProjects()
        .filter(project => (
            project.workspaceId === workspaceId
            && project.projectGroupId === null
        ))
        .map(project => ({
            projectId: project.projectId,
            title: project.title,
            channelName: project.channelName,
            status: project.status,
            projectGroupId: project.projectGroupId,
            workerAmount: project.workerAmount,
            directExpenseAmount: project.directExpenseAmount,
            directRevenueAmount: project.directRevenueAmount
        }));
}

/** 재무 데이터 없이 그룹 기본 정보와 일괄 배정 대상을 하나의 변경으로 전달합니다. */
export type MockGroupChange = { changedAt: string } & (
    | { action: 'SAVE'; group: ProjectGroupRecord; projects: ProjectIdentity[] }
    | { action: 'ASSIGN'; projectGroupId: number | null; projects: ProjectIdentity[] }
    | { action: 'DELETE'; projectGroupId: number }
);

/** 동기화에 실패하면 그룹이나 번호를 남기지 않도록 발행 전에 생성 정보만 준비합니다. */
export function prepareProjectGroup(group: Omit<ProjectGroupRecord, 'projectGroupId'>): ProjectGroupRecord {
    return { ...group, projectGroupId: nextProjectGroupId };
}

const groupChanges = new Map<number, string>();

/** 재가입한 멤버의 대표 변경 판정에 필요한 그룹 기본 정보와 최종 배정만 전달합니다. */
export function readRejoinedGroupChanges(workspaceId: number): MockGroupChange[] {
    const changes: MockGroupChange[] = [];
    for (const group of projectGroups) {
        const changedAt = groupChanges.get(group.projectGroupId);
        if (group.workspaceId === workspaceId && changedAt) changes.push({ action: 'SAVE', group, projects: [], changedAt });
    }
    return [...changes, ...readGroupAssignments(workspaceId)];
}

/** 대상과 그룹을 모두 검증하고, 발행에 성공한 뒤에만 실행할 변경을 반환합니다. */
export function planGroupChange(workspaceId: number, change: MockGroupChange, source: 'local' | 'remote') {
    if (!change || !Number.isFinite(Date.parse(change.changedAt))) return null;
    const id = change.action === 'SAVE' ? change.group?.projectGroupId : change.projectGroupId;
    if (id !== null && (!Number.isSafeInteger(id) || id <= 0)) return null;
    const current = projectGroups.find(item => item.projectGroupId === id);
    if (current && current.workspaceId !== workspaceId) return null;
    if (change.action === 'DELETE') {
        if (id === null || !current || (groupChanges.get(id) ?? '') >= change.changedAt) return null;
        return () => {
            projectGroups = projectGroups.filter(item => item !== current);
            groupChanges.set(id, change.changedAt);
        };
    }
    if (!Array.isArray(change.projects)) return null;
    const ids: number[] = [];
    for (const ref of change.projects) {
        const project = ref && findSyncedProject(workspaceId, ref);
        if (!project) return null;
        ids.push(project.projectId);
    }
    if (change.action === 'ASSIGN') {
        if (id !== null && !current) return null;
        return () => setProjectGroup(ids, id, current?.name ?? null, change.changedAt, source);
    }
    if (change.action !== 'SAVE' || id === null) return null;
    const group = change.group;
    if (group.workspaceId !== workspaceId || (groupChanges.get(id) ?? '') >= change.changedAt
        || (current && group.createdAt !== current.createdAt) || !Number.isFinite(Date.parse(group.createdAt))
        || typeof group.name !== 'string' || !group.name.trim() || group.name.length > 150
        || !['PLANNING', 'ACTIVE', 'COMPLETED', 'CANCELLED'].includes(group.status)
        || ![group.startDate, group.endDate, group.description].every(value => value === null || typeof value === 'string')) return null;
    if (current && current.name !== group.name) ids.push(...readProjectsByGroup(id).map(project => project.projectId));
    return () => {
        groupChanges.set(id, change.changedAt);
        nextProjectGroupId = Math.max(nextProjectGroupId, id + 1);
        projectGroups = current ? projectGroups.map(item => item === current ? group : item) : [...projectGroups, group];
        setProjectGroup(ids, id, group.name, change.changedAt, source);
    };
}
