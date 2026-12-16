import type { ApiResponse } from '../types';
import { findActiveWorkspaceMemberByUserId, publishMockWorkspaceMembershipChange, workspaceAdminError } from '../workspaces/members';
import { withWorkspaceMutation } from '../workspaces/workspaceMutationQueue';
import type {
    ProjectGroupDetail,
    ProjectGroupProject,
    ProjectGroupStatus,
    ProjectGroupSummary
} from '../../types/projectGroup';
import {
    planGroupChange,
    prepareProjectGroup,
    readProjectGroup,
    readProjectGroups,
    readProjectsByGroup,
    readUngroupedProjects,
    type MockGroupChange,
    type StoredProjectGroup
} from './projectGroupStore';
import {
    calculateRoi,
    subtractMoney,
    sumMoney
} from '../../utils/decimal';
import { projectIdentity, readDeletedProjectFinanceByGroup, readProject, readProjects, subscribeProjectChanges } from '../projects/projectStore';
import { requiresContentPerformanceMoveConfirmation } from '../projects/projectGroupChangePolicy';

export type ProjectGroupListRequest = {
    status?: ProjectGroupStatus | 'ALL';
    startDate?: string;
    endDate?: string;
    keyword?: string;
};

export type SaveProjectGroupRequest = {
    name: string;
    description?: string | null;
    startDate?: string | null;
    endDate?: string | null;
    projectIds?: number[];
    confirmContentPerformanceMove?: boolean;
};

export type UpdateProjectGroupRequest = SaveProjectGroupRequest & {
    status: ProjectGroupStatus;
};

type ProjectGroupListResponse = ApiResponse<ProjectGroupSummary[]>;
type ProjectGroupDetailResponse = ApiResponse<ProjectGroupDetail>;
type ProjectGroupMutationResponse = ApiResponse<ProjectGroupDetail>;
type ProjectGroupDeleteResponse = ApiResponse<{ projectGroupId: number }>;
type ProjectListResponse = ApiResponse<ProjectGroupProject[]>;
type AddProjectsToProjectGroupRequest = {
    projectIds: number[];
    confirmContentPerformanceMove?: boolean;
};
type ProjectGroupContentMoveConfirmationRequest = {
    confirmContentPerformanceMove?: boolean;
};

type ProjectGroupMockScenario = 'SUCCESS' | 'EMPTY' | 'SERVER_ERROR';

const STATUS_ORDER: Record<ProjectGroupStatus, number> = {
    ACTIVE: 0,
    PLANNING: 1,
    COMPLETED: 2,
    CANCELLED: 3
};

let mockScenario: ProjectGroupMockScenario = 'SUCCESS';

/** 다른 탭에서 한꺼번에 바뀐 프로젝트의 이전·이후 그룹과 그룹 목록을 각각 한 번만 다시 조회합니다. */
export function subscribeGroupProjectChanges(workspaceId: number, groupId: number | null, refresh: () => void) {
    let queued = false;
    const unsubscribe = subscribeProjectChanges((before, after, source) => {
        if (queued || source !== 'remote' || (after ?? before)?.workspaceId !== workspaceId) return;
        if (![before?.projectGroupId, after?.projectGroupId].some(id => id != null && (groupId === null || id === groupId))) return;
        queued = true;
        queueMicrotask(() => {
            if (queued) refresh();
            queued = false;
        });
    });
    return () => {
        queued = false;
        unsubscribe();
    };
}

/** 수동 테스트에서 정상·빈 목록·서버 오류 상태를 전환합니다. */
export function setProjectGroupsMockScenario(
    scenario: ProjectGroupMockScenario
) {
    mockScenario = scenario;
}

/** 실제 통신과 유사한 로딩 상태를 확인할 수 있도록 Mock 응답을 잠시 지연합니다. */
async function waitForMockResponse() {
    await new Promise(resolve => setTimeout(resolve, 300));
}

/** 선택 문자열을 trim하고 비어 있으면 API null 값으로 정규화합니다. */
function normalizeOptionalValue(value?: string | null): string | null {
    const normalized = value?.trim() ?? '';
    return normalized || null;
}

/** ProjectGroup 이름의 앞뒤 공백과 영문 대소문자를 무시한 중복 비교 키를 만듭니다. */
function normalizeName(value: string): string {
    return value.trim().toLocaleLowerCase();
}

/** 대표 결과물만 사용해 ProjectGroup의 현재·누적 콘텐츠 성과를 계산합니다. */
function aggregateGroupPerformance(projectGroupId: number, mode: 'current' | 'cumulative') {
    const aggregates = readProjects()
        .filter(project => project.projectGroupId === projectGroupId)
        .flatMap(project => project.videoContents
            .filter(content => content.primaryProjectId === project.projectId)
            .map(content => mode === 'current' ? content.currentPerformance : content.cumulativePerformance));
    const includedPublicationCount = aggregates.reduce((sum, item) => sum + item.includedPublicationCount, 0);
    const missingPublicationCount = aggregates.reduce((sum, item) => sum + item.missingPublicationCount, 0);

    return {
        viewCount: aggregates.reduce((sum, item) => sum + item.viewCount, 0),
        likeCount: aggregates.reduce((sum, item) => sum + item.likeCount, 0),
        commentCount: aggregates.reduce((sum, item) => sum + item.commentCount, 0),
        estimatedRevenue: aggregates.reduce((sum, item) => sum + Number(item.estimatedRevenue), 0).toFixed(2),
        completeness: includedPublicationCount === 0 ? 'UNAVAILABLE' as const : missingPublicationCount > 0 ? 'PARTIAL' as const : 'COMPLETE' as const,
        includedPublicationCount,
        missingPublicationCount
    };
}

/** 직접 항목과 연결 Project의 금액을 합산해 목록·상세에서 같은 재무 결과를 사용합니다. */
function toProjectGroupDetail(group: StoredProjectGroup): ProjectGroupDetail {
    const projects = readProjectsByGroup(group.projectGroupId);
    const deletedProjectFinance = readDeletedProjectFinanceByGroup(
        group.projectGroupId
    );
    const directExpenses = group.directExpenses.filter(entry => entry.status === 'ACTIVE');
    const directRevenues = group.directRevenues.filter(entry => entry.status === 'ACTIVE');

    // 무효 항목은 이력 목록에는 남기되 실제 재무 합계에서는 제외합니다.
    const actualCost = sumMoney([
        ...directExpenses.map(entry => entry.amount),
        ...projects.flatMap(project => [
            project.workerAmount,
            project.directExpenseAmount
        ]),
        ...deletedProjectFinance.flatMap(project => [
            project.workerAmount,
            project.directExpenseAmount
        ])
    ]);
    const actualRevenue = sumMoney([
        ...directRevenues.map(entry => entry.amount),
        ...projects.map(project => project.directRevenueAmount),
        ...deletedProjectFinance.map(project => project.directRevenueAmount)
    ]);
    const profit = subtractMoney(actualRevenue, actualCost);

    return {
        ...group,
        projects,
        directExpenses: group.directExpenses.map(entry => ({ ...entry })),
        directRevenues: group.directRevenues.map(entry => ({ ...entry })),
        projectCount: projects.length,
        actualCost,
        actualRevenue,
        profit,
        currentContentPerformance: aggregateGroupPerformance(group.projectGroupId, 'current'),
        cumulativeContentPerformance: aggregateGroupPerformance(group.projectGroupId, 'cumulative'),
        roi: calculateRoi(profit, actualCost)
    };
}

/** 상세 응답에서 목록에 필요한 필드만 복사해 가벼운 요약 항목을 만듭니다. */
function toProjectGroupSummary(group: StoredProjectGroup): ProjectGroupSummary {
    const detail = toProjectGroupDetail(group);
    const {
        projects: _projects,
        directExpenses: _directExpenses,
        directRevenues: _directRevenues,
        roi: _roi,
        ...summary
    } = detail;

    return summary;
}

/** 생성·수정 입력의 필드 규칙과 Workspace 내 이름 중복을 함께 검증합니다. */
function validateProjectGroupRequest(
    workspaceId: number,
    request: SaveProjectGroupRequest,
    currentProjectGroupId?: number
) {
    const errors = [];
    const name = request.name.trim();
    const description = normalizeOptionalValue(request.description);
    const startDate = normalizeOptionalValue(request.startDate);
    const endDate = normalizeOptionalValue(request.endDate);

    if (!name || name.length > 150) {
        errors.push({
            field: 'name',
            value: request.name,
            reason: '프로젝트 그룹 이름은 1자 이상 150자 이하로 입력해 주세요.'
        });
    }

    // 날짜 문자열은 date input이 보장하며 업무상 앞뒤 관계만 서버 Mock에서 재검증합니다.
    if (startDate && endDate && endDate < startDate) {
        errors.push({
            field: 'endDate',
            value: request.endDate ?? null,
            reason: '종료일은 시작일보다 빠를 수 없습니다.'
        });
    }

    const duplicate = readProjectGroups().some(group => (
        group.workspaceId === workspaceId
        && group.projectGroupId !== currentProjectGroupId
        && normalizeName(group.name) === normalizeName(name)
    ));

    return {
        errors,
        duplicate,
        normalized: { name, description, startDate, endDate }
    };
}

/** 현재 Workspace의 ProjectGroup을 필터링하고 확정된 상태·날짜 순서로 반환합니다. */
export async function getWorkspaceProjectGroups(
    workspaceId: number,
    userId: number,
    request: ProjectGroupListRequest = {}
): Promise<ProjectGroupListResponse> {
    await waitForMockResponse();
    const denied = workspaceAdminError(workspaceId, userId);
    if (denied) return denied;

    if (mockScenario === 'SERVER_ERROR') {
        return {
            success: false,
            errorCode: 'INTERNAL_SERVER_ERROR',
            message: '프로젝트 그룹 목록을 불러오지 못했습니다.',
            errors: null
        };
    }

    if (mockScenario === 'EMPTY') {
        return { success: true, data: [] };
    }

    const keyword = request.keyword?.trim().toLocaleLowerCase() ?? '';
    const groups = readProjectGroups()
        .filter(group => group.workspaceId === workspaceId)
        .filter(group => request.status === undefined
            || request.status === 'ALL'
            || group.status === request.status
        )
        .filter(group => !keyword
            || group.name.toLocaleLowerCase().includes(keyword)
            || group.description?.toLocaleLowerCase().includes(keyword)
        )
        .filter(group => !request.startDate
            || group.endDate === null
            || group.endDate >= request.startDate
        )
        .filter(group => !request.endDate
            || group.startDate === null
            || group.startDate <= request.endDate
        )
        .sort((left, right) => {
            const statusDifference = STATUS_ORDER[left.status] - STATUS_ORDER[right.status];
            if (statusDifference !== 0) {
                return statusDifference;
            }

            const leftDate = left.startDate ?? left.createdAt;
            const rightDate = right.startDate ?? right.createdAt;
            return rightDate.localeCompare(leftDate);
        })
        .map(toProjectGroupSummary);

    return { success: true, data: groups };
}

/** Workspace 경계를 확인한 뒤 ProjectGroup 상세와 계산된 재무 요약을 반환합니다. */
export async function getWorkspaceProjectGroup(
    workspaceId: number,
    userId: number,
    projectGroupId: number
): Promise<ProjectGroupDetailResponse> {
    await waitForMockResponse();
    const denied = workspaceAdminError(workspaceId, userId);
    if (denied) return denied;
    const group = readProjectGroup(workspaceId, projectGroupId);

    if (!group) {
        return {
            success: false,
            errorCode: 'PROJECT_GROUP_NOT_FOUND',
            message: '현재 제작팀에서 프로젝트 그룹을 찾을 수 없습니다.',
            errors: null
        };
    }

    return { success: true, data: toProjectGroupDetail(group) };
}

/** 그룹과 연결 대상을 한 번에 발행합니다. 저장 실패 시 그룹 생성과 일괄 배정 모두 취소합니다. */
function saveGroupChange(workspaceId: number, userId: number, change: MockGroupChange) {
    const actor = findActiveWorkspaceMemberByUserId(workspaceId, userId);
    if (!actor || actor.workspaceRole === 'MEMBER') return workspaceAdminError(workspaceId, userId);
    const apply = planGroupChange(workspaceId, change, 'local');
    if (!apply) return { success: false, errorCode: 'INVALID_RESOURCE_STATE', message: '그룹 정보를 다시 확인해 주세요.', errors: null } as const;
    const failure = publishMockWorkspaceMembershipChange({
        kind: 'GROUP', workspaceId, actorUserId: userId, userId,
        workspaceMemberId: actor.workspaceMemberId, joinedAt: actor.joinedAt, change
    });
    if (failure) return failure;
    apply();
    return null;
}

/** 새 ProjectGroup을 PLANNING 상태로 저장하고 선택한 미연결 Project를 함께 연결합니다. */
export async function createWorkspaceProjectGroup(
    workspaceId: number,
    userId: number,
    request: SaveProjectGroupRequest
): Promise<ProjectGroupMutationResponse> {
    return withWorkspaceMutation(workspaceId, 300, () => createGroup(workspaceId, userId, request));
}

/** 그룹 생성 직전에 선택한 모든 프로젝트의 연결 가능 여부를 검사합니다. */
function createGroup(workspaceId: number, userId: number, request: SaveProjectGroupRequest): ProjectGroupMutationResponse {
    const denied = workspaceAdminError(workspaceId, userId);
    if (denied) return denied;
    const validation = validateProjectGroupRequest(workspaceId, request);

    if (validation.errors.length > 0) {
        return {
            success: false,
            errorCode: 'INVALID_INPUT_VALUE',
            message: '입력값을 다시 확인해 주세요.',
            errors: validation.errors
        };
    }

    if (validation.duplicate) {
        return {
            success: false,
            errorCode: 'DUPLICATE_PROJECT_GROUP_NAME',
            message: '같은 이름의 프로젝트 그룹이 이미 있습니다.',
            errors: [{
                field: 'name',
                value: request.name,
                reason: '앞뒤 공백과 영문 대소문자를 무시한 이름이 중복됩니다.'
            }]
        };
    }

    const availableIds = new Set(
        readUngroupedProjects(workspaceId).map(project => project.projectId)
    );
    const requestedProjectIds = request.projectIds ?? [];
    if (requestedProjectIds.some(projectId => !availableIds.has(projectId))) {
        return {
            success: false,
            errorCode: 'PROJECT_ALREADY_GROUPED',
            message: '선택한 프로젝트 중 다른 그룹에 연결된 항목이 있습니다.',
            errors: null
        };
    }

    const requestedProjects = readProjects().filter(project => (
        project.workspaceId === workspaceId
        && requestedProjectIds.includes(project.projectId)
    ));
    if (
        requiresContentPerformanceMoveConfirmation(requestedProjects, 'NEW')
        && !request.confirmContentPerformanceMove
    ) {
        return {
            success: false,
            errorCode: 'CONTENT_PERFORMANCE_MOVE_CONFIRMATION_REQUIRED',
            message: '프로젝트 그룹을 만들고 연결하면 선택한 프로젝트의 콘텐츠 성과가 새 그룹에 집계됩니다.',
            errors: null
        };
    }

    // 모든 연결 대상 검증을 마친 뒤 그룹 생성과 일괄 연결을 연속해서 반영합니다.
    const group = prepareProjectGroup({
        workspaceId,
        ...validation.normalized,
        status: 'PLANNING',
        createdAt: new Date().toISOString(),
    });
    const failure = saveGroupChange(workspaceId, userId, {
        action: 'SAVE', group, projects: requestedProjects.map(projectIdentity), changedAt: group.createdAt
    });
    if (failure) return failure;

    return {
        success: true,
        message: '프로젝트 그룹을 만들었습니다.',
        data: toProjectGroupDetail(readProjectGroup(workspaceId, group.projectGroupId)!)
    };
}

/** ProjectGroup 기본 정보와 상태를 변경하되 연결·재무 이력은 그대로 보존합니다. */
export async function updateWorkspaceProjectGroup(
    workspaceId: number,
    userId: number,
    projectGroupId: number,
    request: UpdateProjectGroupRequest
): Promise<ProjectGroupMutationResponse> {
    return withWorkspaceMutation(workspaceId, 300, () => updateGroup(workspaceId, userId, projectGroupId, request));
}

/** 이름 변경은 연결된 프로젝트에도 전파하며 기존 재무 데이터를 전송하지 않습니다. */
function updateGroup(workspaceId: number, userId: number, projectGroupId: number, request: UpdateProjectGroupRequest): ProjectGroupMutationResponse {
    const denied = workspaceAdminError(workspaceId, userId);
    if (denied) return denied;
    const currentGroup = readProjectGroup(workspaceId, projectGroupId);

    if (!currentGroup) {
        return {
            success: false,
            errorCode: 'PROJECT_GROUP_NOT_FOUND',
            message: '현재 제작팀에서 프로젝트 그룹을 찾을 수 없습니다.',
            errors: null
        };
    }

    const validation = validateProjectGroupRequest(
        workspaceId,
        request,
        projectGroupId
    );
    if (validation.errors.length > 0 || validation.duplicate) {
        return {
            success: false,
            errorCode: validation.duplicate
                ? 'DUPLICATE_PROJECT_GROUP_NAME'
                : 'INVALID_INPUT_VALUE',
            message: validation.duplicate
                ? '같은 이름의 프로젝트 그룹이 이미 있습니다.'
                : '입력값을 다시 확인해 주세요.',
            errors: validation.duplicate
                ? [{
                    field: 'name',
                    value: request.name,
                    reason: '앞뒤 공백과 영문 대소문자를 무시한 이름이 중복됩니다.'
                }]
                : validation.errors
        };
    }

    const updatedGroup: StoredProjectGroup = {
        ...currentGroup,
        ...validation.normalized,
        status: request.status
    };
    const { directExpenses: _expenses, directRevenues: _revenues, ...group } = updatedGroup;
    const failure = saveGroupChange(workspaceId, userId, { action: 'SAVE', group, projects: [], changedAt: new Date().toISOString() });
    if (failure) return failure;

    return {
        success: true,
        message: '프로젝트 그룹 정보를 저장했습니다.',
        data: toProjectGroupDetail(updatedGroup)
    };
}

/** 활성·삭제 Project 이력과 직접 재무 항목이 모두 없는 빈 ProjectGroup만 삭제합니다. */
export async function deleteWorkspaceProjectGroup(
    workspaceId: number,
    userId: number,
    projectGroupId: number
): Promise<ProjectGroupDeleteResponse> {
    return withWorkspaceMutation(workspaceId, 300, () => deleteGroup(workspaceId, userId, projectGroupId));
}

/** 연결·해제와 같은 큐에서 그룹 삭제 가능 여부를 판정합니다. */
function deleteGroup(workspaceId: number, userId: number, projectGroupId: number): ProjectGroupDeleteResponse {
    const denied = workspaceAdminError(workspaceId, userId);
    if (denied) return denied;
    const group = readProjectGroup(workspaceId, projectGroupId);

    if (!group) {
        return {
            success: false,
            errorCode: 'PROJECT_GROUP_NOT_FOUND',
            message: '현재 제작팀에서 프로젝트 그룹을 찾을 수 없습니다.',
            errors: null
        };
    }

    const hasProjects = readProjectsByGroup(projectGroupId).length > 0;
    const hasFinancialEntries = group.directExpenses.length > 0
        || group.directRevenues.length > 0;
    const hasDeletedProjectFinance = readDeletedProjectFinanceByGroup(projectGroupId).length > 0;
    if (hasProjects || hasFinancialEntries || hasDeletedProjectFinance) {
        return {
            success: false,
            errorCode: 'PROJECT_GROUP_IN_USE',
            message: '연결된 프로젝트 또는 비용·수익 이력이 있어 삭제할 수 없습니다. 완료나 취소 상태로 변경해 주세요.',
            errors: null
        };
    }

    const failure = saveGroupChange(workspaceId, userId, { action: 'DELETE', projectGroupId, changedAt: new Date().toISOString() });
    if (failure) return failure;
    return {
        success: true,
        message: '프로젝트 그룹을 삭제했습니다.',
        data: { projectGroupId }
    };
}

/** ProjectGroup 생성·연결 모달에서 사용할 미연결 Project 목록을 반환합니다. */
export async function getUngroupedProjects(
    workspaceId: number,
    userId: number
): Promise<ProjectListResponse> {
    await waitForMockResponse();
    const denied = workspaceAdminError(workspaceId, userId);
    if (denied) return denied;
    return { success: true, data: readUngroupedProjects(workspaceId) };
}

/** 진행 가능한 ProjectGroup에 아직 그룹이 없는 Project들을 일괄 연결합니다. */
export async function addProjectsToProjectGroup(
    workspaceId: number,
    userId: number,
    projectGroupId: number,
    request: AddProjectsToProjectGroupRequest
): Promise<ProjectGroupMutationResponse> {
    return withWorkspaceMutation(workspaceId, 300, () => addProjects(workspaceId, userId, projectGroupId, request));
}

/** 연결과 대표 변경이 겹쳐도 먼저 확정된 그룹을 기준으로 성과 이동을 확인합니다. */
function addProjects(workspaceId: number, userId: number, projectGroupId: number, request: AddProjectsToProjectGroupRequest): ProjectGroupMutationResponse {
    const denied = workspaceAdminError(workspaceId, userId);
    if (denied) return denied;
    const group = readProjectGroup(workspaceId, projectGroupId);

    if (!group) {
        return {
            success: false,
            errorCode: 'PROJECT_GROUP_NOT_FOUND',
            message: '현재 제작팀에서 프로젝트 그룹을 찾을 수 없습니다.',
            errors: null
        };
    }

    if (group.status === 'COMPLETED' || group.status === 'CANCELLED') {
        return {
            success: false,
            errorCode: 'PROJECT_GROUP_CLOSED',
            message: '완료 또는 취소된 그룹에는 프로젝트를 연결할 수 없습니다. 먼저 진행 중으로 변경해 주세요.',
            errors: null
        };
    }

    const availableIds = new Set(
        readUngroupedProjects(workspaceId).map(project => project.projectId)
    );
    if (request.projectIds.some(projectId => !availableIds.has(projectId))) {
        return {
            success: false,
            errorCode: 'PROJECT_ALREADY_GROUPED',
            message: '선택한 프로젝트 중 다른 그룹에 연결된 항목이 있습니다.',
            errors: null
        };
    }

    const requestedProjects = readProjects().filter(project => (
        project.workspaceId === workspaceId
        && request.projectIds.includes(project.projectId)
    ));
    if (
        requiresContentPerformanceMoveConfirmation(requestedProjects, projectGroupId)
        && !request.confirmContentPerformanceMove
    ) {
        return {
            success: false,
            errorCode: 'CONTENT_PERFORMANCE_MOVE_CONFIRMATION_REQUIRED',
            message: '프로젝트를 연결하면 해당 콘텐츠 성과가 이 프로젝트 그룹에 집계됩니다.',
            errors: null
        };
    }

    // 일괄 대상 전체의 검증이 성공한 뒤 한 번에 연결하여 부분 적용을 방지합니다.
    const failure = saveGroupChange(workspaceId, userId, {
        action: 'ASSIGN', projectGroupId, projects: requestedProjects.map(projectIdentity), changedAt: new Date().toISOString()
    });
    if (failure) return failure;
    const updatedGroup = readProjectGroup(workspaceId, projectGroupId);
    return {
        success: true,
        message: '프로젝트를 그룹에 연결했습니다.',
        data: toProjectGroupDetail(updatedGroup ?? group)
    };
}

/** Project 데이터는 유지하면서 현재 ProjectGroup과의 연결만 해제합니다. */
export async function removeProjectFromProjectGroup(
    workspaceId: number,
    userId: number,
    projectGroupId: number,
    projectId: number,
    request: ProjectGroupContentMoveConfirmationRequest = {}
): Promise<ProjectGroupMutationResponse> {
    return withWorkspaceMutation(workspaceId, 300, () => removeProject(workspaceId, userId, projectGroupId, projectId, request));
}

/** 해제 시점의 연결과 성과 이전 동의를 검증합니다. */
function removeProject(
    workspaceId: number, userId: number, projectGroupId: number, projectId: number, request: ProjectGroupContentMoveConfirmationRequest
): ProjectGroupMutationResponse {
    const denied = workspaceAdminError(workspaceId, userId);
    if (denied) return denied;
    const group = readProjectGroup(workspaceId, projectGroupId);
    const project = readProject(workspaceId, projectId);

    if (!group || !project || project.projectGroupId !== projectGroupId) {
        return {
            success: false,
            errorCode: 'PROJECT_NOT_FOUND',
            message: '현재 프로젝트 그룹에서 프로젝트를 찾을 수 없습니다.',
            errors: null
        };
    }

    if (
        requiresContentPerformanceMoveConfirmation([project], null)
        && !request.confirmContentPerformanceMove
    ) {
        return {
            success: false,
            errorCode: 'CONTENT_PERFORMANCE_MOVE_CONFIRMATION_REQUIRED',
            message: '프로젝트 그룹 연결을 해제하면 해당 콘텐츠 성과가 이 그룹의 집계에서 제외됩니다.',
            errors: null
        };
    }

    const failure = saveGroupChange(workspaceId, userId, {
        action: 'ASSIGN', projectGroupId: null, projects: [projectIdentity(project)], changedAt: new Date().toISOString()
    });
    if (failure) return failure;
    return {
        success: true,
        message: '프로젝트 그룹 연결을 해제했습니다.',
        data: toProjectGroupDetail(group)
    };
}
