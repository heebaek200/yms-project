import type { WorkspaceRole } from '../../types/workspace';
import type { WorkspaceMember } from '../../types/workspaceSettings';
import { resolveProjectAccess } from './projectAccess';
import type { ProjectStatus } from '../../types/projectGroup';
import type {
    ProjectDetail,
    ProjectDetailResponse,
    ProjectAccessRole,
    ProjectListPageResponse,
    ProjectVideoType
} from '../../types/project';
import type { ApiResponse } from '../types';
import { findWorkspaceChannel } from '../workspaces/channels';
import { findActiveWorkspaceMemberByUserId, publishMockWorkspaceMembershipChange, readWorkspaceMembers } from '../workspaces/members';
import { withWorkspaceMutation } from '../workspaces/workspaceMutationQueue';
import { readProjectGroup, readProjectGroups } from '../projectGroups/projectGroupStore';
import {
    activePrimaryProjectIds,
    hasOtherTabPrimary,
    insertProject,
    projectDeletionChange,
    projectIdentity,
    projectStateChange,
    readProject,
    readProjects,
    removeProject,
    replaceProject
} from './projectStore';
import {
    toProjectDetailResponse,
    toProjectListItemResponse
} from './projectResponses';
import { requiresContentPerformanceMoveConfirmation } from './projectGroupChangePolicy';

export type ProjectListRequest = {
    view?: 'active' | 'archived';
    status?: ProjectStatus | 'ALL';
    channelId?: number | null;
    projectGroupId?: number | null;
    participation?: 'ALL' | 'MINE';
    keyword?: string;
    page?: number;
};

export type SaveProjectRequest = {
    title: string;
    content?: string | null;
    channelId: number;
    projectGroupId?: number | null;
    videoType: ProjectVideoType;
    status: ProjectStatus;
    dueDate?: string | null;
    plannedUploadDate?: string | null;
};

export type UpdateProjectRequest = SaveProjectRequest & {
    confirmContentPerformanceMove?: boolean;
};

export type DeleteProjectRequest = {
    primaryProjectReassignments?: Array<{
        videoContentId: number;
        newPrimaryProjectId: number;
    }>;
    confirmContentPerformanceMove?: boolean;
};

type ProjectMutationContext = {
    userId: number;
    userName: string;
    workspaceRole: WorkspaceRole;
};

const EDITABLE_STATUSES: ProjectStatus[] = ['PLANNING', 'EDITING', 'REVIEW', 'UPLOADED', 'CANCELLED'];
const ACTIVE_STATUSES: ProjectStatus[] = ['PLANNING', 'EDITING', 'REVIEW'];
const MOCK_DELAY_MS = 250;

/** 실제 API의 로딩 상태를 확인할 수 있도록 Project Mock 호출을 잠시 지연합니다. */
async function waitForMockResponse() {
    await new Promise(resolve => setTimeout(resolve, MOCK_DELAY_MS));
}

/** 날짜와 선택 텍스트의 빈 값을 REST 응답의 null로 정규화합니다. */
function optional(value?: string | null): string | null {
    return value?.trim() || null;
}

/** 조회 권한이 있는지 제작팀 관리 권한과 활성 참여 정보를 함께 확인합니다. */
export function canViewProject(project: ProjectDetail, context: Pick<ProjectMutationContext, 'workspaceRole' | 'userId'>): boolean {
    return resolveProjectAccess(project, context.userId) !== null;
}

/** 프로젝트와의 직접 관계를 우선해 목록 카드에 표시할 현재 사용자의 접근 역할을 계산합니다. */
function getProjectAccessRole(project: ProjectDetail, actor: WorkspaceMember): ProjectAccessRole | null {
    const member = project.members.find(item => item.workspaceMemberId === actor.workspaceMemberId && item.active);

    if (member?.isOwner) return 'PROJECT_OWNER';
    if (member?.permission === 'EDIT') return 'PROJECT_EDITOR';
    if (member?.permission === 'VIEW') return 'PROJECT_VIEWER';
    if (actor.workspaceRole === 'ADMIN') return 'WORKSPACE_ADMIN';
    if (actor.workspaceRole === 'OWNER') return 'WORKSPACE_OWNER';
    return null;
}

/** 현재 Project가 성과 집계 대상인 VideoContent만 사용해 목록 성과를 중복 없이 합산합니다. */
function getProjectCurrentPerformance(project: ProjectDetail) {
    const aggregates = project.videoContents
        .filter(content => content.primaryProjectId === project.projectId)
        .map(content => content.currentPerformance);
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

/** 공통 생성·수정 필드를 서버 경계에서 검증하고 정규화합니다. */
function validateProjectRequest(workspaceId: number, request: SaveProjectRequest) {
    const errors = [];
    const title = request.title.trim();
    const content = optional(request.content);
    const dueDate = optional(request.dueDate);
    const plannedUploadDate = optional(request.plannedUploadDate);
    const channel = findWorkspaceChannel(workspaceId, request.channelId);

    if (!title || title.length > 150) errors.push({ field: 'title', value: request.title, reason: '프로젝트 제목은 1자 이상 150자 이하로 입력해 주세요.' });
    if (content && content.length > 2000) errors.push({ field: 'content', value: request.content ?? null, reason: '내용은 2000자 이하로 입력해 주세요.' });
    if (!channel || !channel.active) errors.push({ field: 'channelId', value: String(request.channelId), reason: '사용 중인 채널을 선택해 주세요.' });
    if (request.videoType !== 'LONG' && request.videoType !== 'SHORTS') errors.push({ field: 'videoType', value: request.videoType, reason: '영상 유형을 선택해 주세요.' });
    if (!EDITABLE_STATUSES.includes(request.status)) errors.push({ field: 'status', value: request.status, reason: '올바른 프로젝트 상태를 선택해 주세요.' });
    if (dueDate && plannedUploadDate && dueDate > plannedUploadDate) errors.push({ field: 'plannedUploadDate', value: plannedUploadDate, reason: '업로드 예정일은 마감일보다 빠를 수 없습니다.' });
    if (request.projectGroupId != null && !readProjectGroup(workspaceId, request.projectGroupId)) errors.push({ field: 'projectGroupId', value: String(request.projectGroupId), reason: '현재 제작팀의 프로젝트 그룹을 선택해 주세요.' });

    return { errors, normalized: { title, content, dueDate, plannedUploadDate, channel } };
}

/** 프로젝트 목록에 URL 기반 AND 필터와 참여 권한, 최신순 페이지네이션을 적용합니다. */
export async function getWorkspaceProjects(
    workspaceId: number,
    request: ProjectListRequest,
    context: ProjectMutationContext
): Promise<ApiResponse<ProjectListPageResponse>> {
    await waitForMockResponse();
    const actor = findActiveWorkspaceMemberByUserId(workspaceId, context.userId);
    if (!actor) return { success: false, errorCode: 'FORBIDDEN_WORKSPACE_ACCESS', message: '현재 제작팀에 접근할 권한이 없습니다.', errors: null };
    const view = request.view ?? 'active';
    const page = Math.max(1, request.page ?? 1);
    const pageSize = 6;
    const keyword = request.keyword?.trim().toLocaleLowerCase() ?? '';

    const filtered = readProjects()
        .filter(project => project.workspaceId === workspaceId && getProjectAccessRole(project, actor) !== null)
        .filter(project => view === 'archived' ? project.archivedAt !== null : project.archivedAt === null)
        .filter(project => !request.status || request.status === 'ALL' || project.status === request.status)
        .filter(project => !request.channelId || project.channelId === request.channelId)
        .filter(project => !request.projectGroupId || project.projectGroupId === request.projectGroupId)
        .filter(project => request.participation !== 'MINE' || project.members.some(member => member.workspaceMemberId === actor.workspaceMemberId && member.active))
        .filter(project => !keyword || project.title.toLocaleLowerCase().includes(keyword) || project.content?.toLocaleLowerCase().includes(keyword))
        .sort((left, right) => right.updatedAt.localeCompare(left.updatedAt));
    const items = filtered.slice((page - 1) * pageSize, page * pageSize).map(project => (
        toProjectListItemResponse(
            project,
            {
                isParticipant: project.members.some(member => member.workspaceMemberId === actor.workspaceMemberId && member.active),
                // 권한 필터를 통과한 항목은 프로젝트 관계 또는 제작팀 관리 역할 중 하나가 반드시 존재합니다.
                myAccessRole: getProjectAccessRole(project, actor) as ProjectAccessRole
            },
            getProjectCurrentPerformance(project),
            actor.workspaceRole
        )
    ));

    return { success: true, data: { items, page, pageSize, totalCount: filtered.length, totalPages: Math.max(1, Math.ceil(filtered.length / pageSize)) } };
}

/** 프로젝트 상세를 Workspace와 조회 권한 경계 안에서 반환합니다. */
export async function getWorkspaceProject(workspaceId: number, projectId: number, context: ProjectMutationContext): Promise<ApiResponse<ProjectDetailResponse>> {
    await waitForMockResponse();
    const project = readProject(workspaceId, projectId);
    const access = project && resolveProjectAccess(project, context.userId);
    if (!project || !access) return { success: false, errorCode: 'PROJECT_NOT_FOUND', message: '현재 제작팀에서 확인할 수 있는 프로젝트가 없습니다.', errors: null };
    return { success: true, data: toProjectDetailResponse(project, access) };
}

/** ACTIVE 멤버를 소유자 겸 EDIT 참여자로 등록하며 결과물·게시물은 별도 흐름에서 생성합니다. */
export async function createWorkspaceProject(workspaceId: number, request: SaveProjectRequest, context: ProjectMutationContext): Promise<ApiResponse<ProjectDetailResponse>> {
    return withWorkspaceMutation(workspaceId, MOCK_DELAY_MS, () => createProject(workspaceId, request, context));
}

/** 생성 완료와 동시에 다른 탭의 이탈 영향에도 최초 소유자를 반영합니다. */
function createProject(workspaceId: number, request: SaveProjectRequest, context: ProjectMutationContext): ApiResponse<ProjectDetailResponse> {
    const member = findActiveWorkspaceMemberByUserId(workspaceId, context.userId);
    if (!member) return { success: false, errorCode: 'FORBIDDEN_WORKSPACE_ACCESS', message: '현재 제작팀의 활동 중인 멤버만 프로젝트를 만들 수 있습니다.', errors: null };
    if (member.workspaceRole === 'MEMBER' && request.projectGroupId != null) {
        return { success: false, errorCode: 'PROJECT_GROUP_EDIT_FORBIDDEN', message: '프로젝트 그룹은 제작팀 소유자 또는 관리자만 지정할 수 있습니다.', errors: null };
    }
    const validation = validateProjectRequest(workspaceId, request);
    if (request.status !== 'PLANNING' && request.status !== 'EDITING') validation.errors.push({ field: 'status', value: request.status, reason: '생성 상태는 준비 중 또는 편집 중에서 선택해 주세요.' });
    if (validation.errors.length > 0 || !validation.normalized.channel) return { success: false, errorCode: 'INVALID_INPUT_VALUE', message: '입력값을 다시 확인해 주세요.', errors: validation.errors };

    const group = request.projectGroupId ? readProjectGroup(workspaceId, request.projectGroupId) : null;
    // 탭이 달라도 같은 생성을 식별하되 멤버 정보·금액·참여 이력은 공유하지 않습니다.
    const project = {
        creationId: crypto.getRandomValues(new Uint32Array(4)).join('-'), createdAt: new Date().toISOString(),
        title: validation.normalized.title, content: validation.normalized.content,
        channelId: validation.normalized.channel.channelId, channelName: validation.normalized.channel.name,
        projectGroupId: group?.projectGroupId ?? null, projectGroupName: group?.name ?? null,
        videoType: request.videoType, status: request.status,
        dueDate: validation.normalized.dueDate, plannedUploadDate: validation.normalized.plannedUploadDate
    };
    const failure = publishMockWorkspaceMembershipChange({
        kind: 'CREATED', project, workspaceId, actorUserId: member.userId,
        workspaceMemberId: member.workspaceMemberId, userId: member.userId, joinedAt: member.joinedAt
    });
    if (failure) return failure;
    const created = insertProject(workspaceId, project, member);
    return { success: true, message: '프로젝트를 만들었습니다.', data: toProjectDetailResponse(created, member) };
}

/** 대표 변경 권한에 쓰는 그룹과 제작 상태를 한 번에 발행한 뒤 원본을 교체합니다. */
function saveProjectState(before: ProjectDetail, updated: ProjectDetail, userId: number) {
    const stateChanged = before.status !== updated.status || before.archivedAt !== updated.archivedAt;
    const groupChanged = before.projectGroupId !== updated.projectGroupId;
    if (stateChanged || groupChanged) {
        const actor = findActiveWorkspaceMemberByUserId(updated.workspaceId, userId);
        if (!actor) return { success: false, errorCode: 'FORBIDDEN_WORKSPACE_ACCESS', message: '제작팀 권한이 없습니다.', errors: null } as const;
        const sender = { workspaceId: updated.workspaceId, actorUserId: userId, userId,
            workspaceMemberId: actor.workspaceMemberId, joinedAt: actor.joinedAt };
        const failure = publishMockWorkspaceMembershipChange(groupChanged ? {
            ...sender, kind: 'GROUP',
            change: { action: 'ASSIGN', projectGroupId: updated.projectGroupId,
                projects: [projectIdentity(updated)], changedAt: updated.updatedAt },
            state: stateChanged ? projectStateChange(updated) : undefined
        } : { ...sender, kind: 'STATE', state: projectStateChange(updated) });
        if (failure) return failure;
    }
    replaceProject(updated);
    return null;
}

/** 수정 권한과 ProjectGroup 권한을 분리하고 Project 기본값만 변경합니다. */
export async function updateWorkspaceProject(workspaceId: number, projectId: number, request: UpdateProjectRequest, context: ProjectMutationContext): Promise<ApiResponse<ProjectDetailResponse>> {
    // 제목만 편집한 요청에는 큐 대기 중 다른 탭이 확정한 그룹을 그대로 사용합니다.
    const originalGroupId = readProject(workspaceId, projectId)?.projectGroupId;
    return withWorkspaceMutation(workspaceId, MOCK_DELAY_MS, () =>
        updateProject(workspaceId, projectId, request, context, originalGroupId));
}

/** 기본 정보 수정으로도 제작 단계 복귀와 보관 해제가 가능하므로 변경 큐 안에서 다시 검사합니다. */
function updateProject(
    workspaceId: number, projectId: number, submitted: UpdateProjectRequest, context: ProjectMutationContext,
    originalGroupId: number | null | undefined
): ApiResponse<ProjectDetailResponse> {
    const project = readProject(workspaceId, projectId);
    const access = project && resolveProjectAccess(project, context.userId);
    if (!project || !access?.canEdit) return { success: false, errorCode: 'PROJECT_EDIT_FORBIDDEN', message: '프로젝트를 수정할 권한이 없습니다.', errors: null };
    const changeGroup = submitted.projectGroupId !== undefined && submitted.projectGroupId !== originalGroupId;
    const request = changeGroup ? submitted : { ...submitted, projectGroupId: project.projectGroupId };
    if (changeGroup && project.projectGroupId !== originalGroupId && project.projectGroupId !== request.projectGroupId) {
        return { success: false, errorCode: 'PROJECT_GROUP_CHANGED', message: '프로젝트 그룹이 변경됐습니다. 이동할 그룹과 집계 영향을 다시 확인해 주세요.', errors: null };
    }
    const validation = validateProjectRequest(workspaceId, request);
    if (validation.errors.length > 0 || !validation.normalized.channel) return { success: false, errorCode: 'INVALID_INPUT_VALUE', message: '입력값을 다시 확인해 주세요.', errors: validation.errors };
    const isAdmin = access.isManager;
    if (!isAdmin && (
        request.projectGroupId !== project.projectGroupId
    )) return { success: false, errorCode: 'PROJECT_GROUP_EDIT_FORBIDDEN', message: '프로젝트 그룹은 제작팀 소유자 또는 관리자만 변경할 수 있습니다.', errors: null };

    const contentPerformanceMoves = requiresContentPerformanceMoveConfirmation(
        [project],
        request.projectGroupId ?? null
    );
    if (contentPerformanceMoves && !request.confirmContentPerformanceMove) {
        return { success: false, errorCode: 'CONTENT_PERFORMANCE_MOVE_CONFIRMATION_REQUIRED', message: '프로젝트 그룹을 변경하면 이 프로젝트가 성과 집계 대상인 콘텐츠의 성과도 이동합니다.', errors: null };
    }

    const now = new Date().toISOString();
    const group = request.projectGroupId ? readProjectGroup(workspaceId, request.projectGroupId) : null;
    const updated: ProjectDetail = { ...project, title: validation.normalized.title, content: validation.normalized.content, channelId: validation.normalized.channel.channelId, channelName: validation.normalized.channel.name, projectGroupId: isAdmin ? group?.projectGroupId ?? null : project.projectGroupId, projectGroupName: isAdmin ? group?.name ?? null : project.projectGroupName, videoType: request.videoType, status: request.status, dueDate: validation.normalized.dueDate, plannedUploadDate: validation.normalized.plannedUploadDate, archivedAt: project.archivedAt && ACTIVE_STATUSES.includes(request.status) ? null : project.archivedAt, updatedAt: now, statusHistory: request.status === project.status ? project.statusHistory : [...project.statusHistory, { status: request.status, changedAt: now, changedByName: context.userName }] };
    const failure = saveProjectState(project, updated, context.userId);
    if (failure) return failure;
    return { success: true, message: '프로젝트를 저장했습니다.', data: toProjectDetailResponse(updated, access) };
}

/** 다른 기본 정보를 덮어쓰지 않고 Project 상태와 상태 변경 이력만 갱신합니다. */
export async function updateWorkspaceProjectStatus(
    workspaceId: number,
    projectId: number,
    status: ProjectStatus,
    context: ProjectMutationContext
): Promise<ApiResponse<ProjectDetailResponse>> {
    return withWorkspaceMutation(workspaceId, MOCK_DELAY_MS, () => updateProjectStatus(workspaceId, projectId, status, context));
}

/** 참여자 변경과 같은 순서로 프로젝트 상태 전이를 검증합니다. */
function updateProjectStatus(workspaceId: number, projectId: number, status: ProjectStatus, context: ProjectMutationContext): ApiResponse<ProjectDetailResponse> {
    const project = readProject(workspaceId, projectId);
    const access = project && resolveProjectAccess(project, context.userId);
    if (!project || !access?.canEdit) {
        return { success: false, errorCode: 'PROJECT_EDIT_FORBIDDEN', message: '프로젝트 상태를 변경할 권한이 없습니다.', errors: null };
    }
    if (!EDITABLE_STATUSES.includes(status)) {
        return { success: false, errorCode: 'INVALID_INPUT_VALUE', message: '올바른 프로젝트 상태를 선택해 주세요.', errors: [{ field: 'status', value: status, reason: '올바른 프로젝트 상태를 선택해 주세요.' }] };
    }
    if (status === project.status) {
        return { success: true, message: '프로젝트 상태가 이미 선택한 값입니다.', data: toProjectDetailResponse(project, access) };
    }

    const now = new Date().toISOString();
    const updated: ProjectDetail = {
        ...project,
        status,
        // 보관된 Project를 다시 제작 단계로 돌리면 기존 정책에 따라 활성 목록으로 복원합니다.
        archivedAt: project.archivedAt && ACTIVE_STATUSES.includes(status) ? null : project.archivedAt,
        updatedAt: now,
        statusHistory: [...project.statusHistory, { status, changedAt: now, changedByName: context.userName }]
    };
    const failure = saveProjectState(project, updated, context.userId);
    if (failure) return failure;
    return { success: true, message: '프로젝트 상태를 변경했습니다.', data: toProjectDetailResponse(updated, access) };
}

/** 완료·취소 프로젝트를 보관하거나 다시 활성 목록으로 복원합니다. */
export async function setWorkspaceProjectArchived(workspaceId: number, projectId: number, archived: boolean, context: ProjectMutationContext): Promise<ApiResponse<ProjectDetailResponse>> {
    return withWorkspaceMutation(workspaceId, MOCK_DELAY_MS, () => setProjectArchived(workspaceId, projectId, archived, context));
}

/** 보관 요청과 소유권 이전이 겹치면 앞선 요청이 확정한 소유자와 상태를 사용합니다. */
function setProjectArchived(workspaceId: number, projectId: number, archived: boolean, context: ProjectMutationContext): ApiResponse<ProjectDetailResponse> {
    const project = readProject(workspaceId, projectId);
    const access = project && resolveProjectAccess(project, context.userId);
    if (!project || !access?.canManageProject) return { success: false, errorCode: 'PROJECT_ARCHIVE_FORBIDDEN', message: '프로젝트를 보관할 권한이 없습니다.', errors: null };
    if (archived && project.status !== 'UPLOADED' && project.status !== 'CANCELLED') return { success: false, errorCode: 'PROJECT_STATUS_NOT_ARCHIVABLE', message: '업로드 완료 또는 취소 상태의 프로젝트만 보관할 수 있습니다.', errors: null };
    const now = new Date().toISOString();
    const updated = { ...project, archivedAt: archived ? project.archivedAt ?? now : null, updatedAt: now };
    const failure = saveProjectState(project, updated, context.userId);
    if (failure) return failure;
    return { success: true, message: archived ? '프로젝트를 보관했습니다.' : '프로젝트를 활성 목록으로 복원했습니다.', data: toProjectDetailResponse(updated, access) };
}

/** 소유자 또는 제작팀 관리자가 프로젝트를 논리 삭제해 모든 일반 조회에서 제외합니다. */
export async function deleteWorkspaceProject(workspaceId: number, projectId: number, context: ProjectMutationContext, request: DeleteProjectRequest = {}): Promise<ApiResponse<{ projectId: number }>> {
    return withWorkspaceMutation(workspaceId, MOCK_DELAY_MS, () => deleteProject(workspaceId, projectId, context, request));
}

const invalidReassignment = {
    success: false, errorCode: 'INVALID_INPUT_VALUE',
    message: '삭제할 프로젝트가 대표인 콘텐츠마다 새 대표를 한 번만 지정해 주세요.', errors: null
} as const;

/** 멤버 제외와 같은 변경 큐 안에서 삭제 권한과 대표 변경 조건을 최종 확인합니다. */
async function deleteProject(
    workspaceId: number, projectId: number, context: ProjectMutationContext, request: DeleteProjectRequest
): Promise<ApiResponse<{ projectId: number }>> {
    const otherPrimary = await hasOtherTabPrimary(workspaceId, projectId);
    const project = readProject(workspaceId, projectId);
    const access = project && resolveProjectAccess(project, context.userId);
    if (!project || !access?.canManageProject) return { success: false, errorCode: 'PROJECT_DELETE_FORBIDDEN', message: '프로젝트를 삭제할 권한이 없습니다.', errors: null };
    const primaryContents = project.videoContents.filter(content => content.primaryProjectId === projectId);
    const assignments = request.primaryProjectReassignments ?? [];
    const replacements = new Map<number, number>();
    // Map으로 합치기 전에 같은 콘텐츠의 중복 지정과 다른 대표의 콘텐츠를 거부합니다.
    if (!Array.isArray(assignments)) return invalidReassignment;
    for (const item of assignments) {
        if (!Number.isSafeInteger(item?.videoContentId) || item.videoContentId <= 0
            || !Number.isSafeInteger(item.newPrimaryProjectId) || item.newPrimaryProjectId <= 0
            || replacements.has(item.videoContentId)
            || !primaryContents.some(content => content.videoContentId === item.videoContentId)) return invalidReassignment;
        replacements.set(item.videoContentId, item.newPrimaryProjectId);
    }
    if (otherPrimary) return {
        success: false, errorCode: 'PRIMARY_PROJECT_REASSIGNMENT_REQUIRED',
        message: '다른 탭에서 등록한 콘텐츠의 성과 집계 프로젝트를 먼저 변경하거나 연결을 해제해 주세요.', errors: null
    };

    const confirmed = new Map<number, ProjectDetail>();
    for (const content of primaryContents) {
        const activeCandidates = activePrimaryProjectIds(workspaceId, projectId, content.connectedProjectIds);
        const replacementId = replacements.get(content.videoContentId);
        if (activeCandidates.length === 0 && replacementId === undefined) continue;
        const replacement = replacementId !== undefined && activeCandidates.includes(replacementId)
            ? readProject(workspaceId, replacementId) : null;
        if (!replacement) return { success: false, errorCode: 'PRIMARY_PROJECT_REASSIGNMENT_REQUIRED', message: `${content.title} 콘텐츠의 새 성과 집계 프로젝트를 선택해 주세요.`, errors: null };

        const crossesGroupBoundary = project.projectGroupId !== replacement.projectGroupId;
        if (crossesGroupBoundary && !access.isManager) return { success: false, errorCode: 'PRIMARY_PROJECT_GROUP_PERMISSION_REQUIRED', message: '프로젝트 그룹 경계를 넘는 집계 프로젝트 변경은 제작팀 소유자 또는 관리자만 할 수 있습니다.', errors: null };
        if (!crossesGroupBoundary && !resolveProjectAccess(replacement, context.userId)?.canEdit) return { success: false, errorCode: 'PRIMARY_PROJECT_EDIT_FORBIDDEN', message: '새 성과 집계 프로젝트를 관리할 권한이 없습니다.', errors: null };
        if (
            crossesGroupBoundary
            && content.cumulativePerformance.includedPublicationCount > 0
            && !request.confirmContentPerformanceMove
        ) return { success: false, errorCode: 'CONTENT_PERFORMANCE_MOVE_CONFIRMATION_REQUIRED', message: '프로젝트를 삭제하면 콘텐츠 성과가 새 프로젝트 그룹으로 이동합니다. 실제 비용·수익은 이동하지 않습니다.', errors: null };

        confirmed.set(content.videoContentId, replacement);
    }

    // 동기화 저장이 실패하면 대표 프로젝트와 비용 이력도 삭제 전 상태로 남겨야 합니다.
    const owner = readWorkspaceMembers(workspaceId).find(member => member.workspaceMemberId === project.ownerWorkspaceMemberId);
    if (!owner) return { success: false, errorCode: 'PROJECT_MEMBER_STATE_CHANGED', message: '프로젝트 소유자 상태를 확인해 주세요.', errors: null };
    const deletion = projectDeletionChange(project, confirmed, context.userName);
    const failure = publishMockWorkspaceMembershipChange({
        kind: 'DELETED', deletion, workspaceId, actorUserId: context.userId,
        workspaceMemberId: owner.workspaceMemberId, userId: owner.userId, joinedAt: owner.joinedAt
    });
    if (failure) return failure;

    const channelNameAtDeletion = findWorkspaceChannel(
        workspaceId,
        project.channelId
    )?.name ?? project.channelName;
    removeProject(projectId, channelNameAtDeletion, deletion);
    return { success: true, message: '프로젝트를 삭제했습니다. 비용·수익과 정산 이력은 유지됩니다.', data: { projectId } };
}

/** 프로젝트 그룹 선택지를 관리자 전체 또는 MEMBER가 참여 중인 프로젝트 범위로 제한합니다. */
export function getProjectGroupOptions(workspaceId: number, context: ProjectMutationContext) {
    const actor = findActiveWorkspaceMemberByUserId(workspaceId, context.userId);
    if (!actor) return [];
    const visibleGroupIds = actor.workspaceRole === 'MEMBER'
        ? new Set(readProjects()
            .filter(project => project.workspaceId === workspaceId && getProjectAccessRole(project, actor) !== null)
            .map(project => project.projectGroupId)
            .filter((projectGroupId): projectGroupId is number => projectGroupId !== null))
        : null;
    return readProjectGroups()
        .filter(group => group.workspaceId === workspaceId)
        .filter(group => visibleGroupIds === null || visibleGroupIds.has(group.projectGroupId))
        .map(group => ({ projectGroupId: group.projectGroupId, name: group.name }));
}
