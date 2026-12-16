import type { AuthUser, UserRole } from '../../types/auth';
import { PROFESSIONAL_ROLE_OPTIONS } from '../../professionalRoles';
import type { WorkspaceRole } from '../../types/workspace';
import type {
    WorkspaceDepartureImpact,
    WorkspaceMember,
    WorkspaceMemberStatus
} from '../../types/workspaceSettings';
import type { ApiFailureResponse, ApiResponse, ApiSuccessResponse } from '../types';
import { normalizeAccountEmail } from '../auth/mockAccounts';
import { planGroupChange, readRejoinedGroupChanges, type MockGroupChange } from '../projectGroups/projectGroupStore';
import {
    applyProjectParticipation,
    applyVideoLink,
    countOwnedProjects,
    deactivateProjectMemberships,
    findSyncedProject,
    getProjectMemberId,
    hasProjectCreation,
    hasValidTransferredOwners,
    insertProject,
    readDepartureProjectChanges,
    readProjectMemberHistories,
    readProject,
    readWorkspaceDepartureProjectImpact,
    syncDepartureProjectChanges,
    syncProjectState,
    validProjectState,
    validProjectSnapshot,
    type MockDepartureProjectChange,
    type MockOwnedProjectDeletion,
    type MockParticipationChange,
    type MockProjectCreation,
    type MockProjectState,
    type MockVideoLink,
    type MockOwnerTransfer
} from '../projects/projectStore';
import { withWorkspaceMutation } from './workspaceMutationQueue';
import { isRestoringMembership, trackMembershipReplay } from './workspaceReplay';
import { receiveVideoUpdate, type MockVideoUpdate } from '../projects/videoContentChanges';
import { workspaceListPage, type WorkspaceListPage } from './workspaceListPage';

type StoredWorkspaceMember = Omit<WorkspaceMember, 'ownedProjectCount'>;

export type WorkspaceMemberListRequest = {
    keyword?: string;
    status?: WorkspaceMemberStatus | 'ALL';
    professionalRole?: UserRole | 'ALL';
    workspaceRole?: WorkspaceRole | 'ALL';
};

export type WorkspaceMemberPageRequest = WorkspaceMemberListRequest & {
    workspaceMemberId?: number;
    page?: number;
    size?: number;
};

export type WorkspaceMemberListResponse =
    ApiSuccessResponse<WorkspaceMember[]>;
export type WorkspaceMemberResponse = ApiResponse<WorkspaceMember>;
export type WorkspaceDepartureImpactResponse =
    ApiResponse<WorkspaceDepartureImpact>;

// 권한 경계와 모든 필터를 한 화면에서 검증할 수 있는 제작팀별 Mock 멤버 저장소입니다.
let mockMembers: Record<number, StoredWorkspaceMember[]> = {
    1: [
        {
            workspaceMemberId: 101,
            userId: 24601,
            name: '테스트 사용자',
            email: 'test@test.com',
            professionalRoles: ['CREATOR', 'EDITOR'],
            workspaceRole: 'OWNER',
            status: 'ACTIVE',
            joinedAt: '2026-01-08T10:00:00+09:00',
            leftAt: null
        },
        {
            workspaceMemberId: 102,
            userId: 24602,
            name: '윤공동',
            email: 'co-owner@yms.test',
            professionalRoles: ['PLANNER', 'WRITER'],
            workspaceRole: 'OWNER',
            status: 'ACTIVE',
            joinedAt: '2026-02-12T14:30:00+09:00',
            leftAt: null
        },
        {
            workspaceMemberId: 103,
            userId: 24603,
            name: '김관리',
            email: 'admin@yms.test',
            professionalRoles: ['VIDEOGRAPHER'],
            workspaceRole: 'ADMIN',
            status: 'ACTIVE',
            joinedAt: '2026-03-03T09:20:00+09:00',
            leftAt: null
        },
        {
            workspaceMemberId: 104,
            userId: 24604,
            name: '이편집',
            email: 'editor@yms.test',
            professionalRoles: ['EDITOR', 'THUMBNAILER'],
            workspaceRole: 'MEMBER',
            status: 'ACTIVE',
            joinedAt: '2026-04-18T17:10:00+09:00',
            leftAt: null
        },
        {
            workspaceMemberId: 105,
            userId: 24605,
            name: '박휴식',
            email: 'left@yms.test',
            professionalRoles: ['WRITER'],
            workspaceRole: 'MEMBER',
            status: 'LEFT',
            joinedAt: '2026-02-01T11:00:00+09:00',
            leftAt: '2026-09-01T11:00:00+09:00'
        },
        {
            workspaceMemberId: 106,
            userId: 24606,
            name: '최제외',
            email: 'removed@yms.test',
            professionalRoles: ['VIDEOGRAPHER'],
            workspaceRole: 'MEMBER',
            status: 'REMOVED',
            joinedAt: '2026-05-01T11:00:00+09:00',
            leftAt: '2026-09-15T11:00:00+09:00'
        }
    ],
    2: [
        {
            workspaceMemberId: 201,
            userId: 24621,
            name: '샘플 크리에이터',
            email: 'creator@sample.test',
            professionalRoles: ['CREATOR'],
            workspaceRole: 'OWNER',
            status: 'ACTIVE',
            joinedAt: '2026-01-10T10:00:00+09:00',
            leftAt: null
        },
        {
            workspaceMemberId: 202,
            userId: 24601,
            name: '테스트 사용자',
            email: 'test@test.com',
            professionalRoles: ['EDITOR'],
            workspaceRole: 'MEMBER',
            status: 'ACTIVE',
            joinedAt: '2026-08-20T14:00:00+09:00',
            leftAt: null
        }
    ],
    7: [
        {
            workspaceMemberId: 701,
            userId: 24601,
            name: '테스트 사용자',
            email: 'test@test.com',
            professionalRoles: ['CREATOR', 'EDITOR'],
            workspaceRole: 'ADMIN',
            status: 'LEFT',
            joinedAt: '2026-04-01T10:00:00+09:00',
            leftAt: '2026-09-10T16:00:00+09:00'
        }
    ]
};

let nextWorkspaceMemberId = 702;
// 공개 응답의 최초 가입일을 유지하면서 재가입 전 신호를 걸러냅니다.
const reactivatedAt = new WeakMap<StoredWorkspaceMember, number>();
// 비활성 계정에는 이탈 당시 자신이 소유했던 프로젝트의 처리 결과만 복구합니다.
const departureChanges = new WeakMap<StoredWorkspaceMember, MockDepartureProjectChange[]>();

/** 전달받은 제작팀의 Mock 멤버 배열을 초기화 없이 안전하게 반환합니다. */
function getMemberStore(workspaceId: number) {
    if (!mockMembers[workspaceId]) {
        mockMembers[workspaceId] = [];
    }

    return mockMembers[workspaceId];
}

/** 저장된 멤버에 비삭제 프로젝트 소유 수를 계산해 최신 API 응답을 만듭니다. */
function toWorkspaceMember(
    workspaceId: number,
    member: StoredWorkspaceMember
): WorkspaceMember {
    return {
        ...member,
        ownedProjectCount: countOwnedProjects(
            workspaceId,
            member.workspaceMemberId
        )
    };
}

/** Project 생성·권한 검증에서 현재 사용자의 ACTIVE 멤버십을 조회합니다. */
export function findActiveWorkspaceMemberByUserId(
    workspaceId: number,
    userId: number
): WorkspaceMember | null {
    if (isRestoringMembership(userId)) return null;
    const member = getMemberStore(workspaceId).find(item => (
        item.userId === userId && item.status === 'ACTIVE'
    ));
    return member ? toWorkspaceMember(workspaceId, member) : null;
}

/** 관리자 전용 요청을 처리하기 직전에 현재 제작팀 소속과 관리 권한을 검사합니다. */
export function workspaceAdminError(workspaceId: number, userId: number): ApiFailureResponse | null {
    const actor = findActiveWorkspaceMemberByUserId(workspaceId, userId);
    if (actor?.workspaceRole === 'OWNER' || actor?.workspaceRole === 'ADMIN') return null;
    return {
        success: false,
        errorCode: actor ? 'FORBIDDEN_WORKSPACE_ADMIN' : 'FORBIDDEN_WORKSPACE_ACCESS',
        message: actor ? '제작팀 소유자 또는 관리자만 이용할 수 있습니다.' : '현재 제작팀에 접근할 권한이 없습니다.',
        errors: null
    };
}

/** Project Member 후보와 응답 조합에서 최신 Workspace 멤버를 지연 없이 복사해 사용합니다. */
export function readWorkspaceMembers(workspaceId: number): WorkspaceMember[] {
    return getMemberStore(workspaceId).map(member => toWorkspaceMember(workspaceId, member));
}

/** 다른 탭에서 확인된 제작팀 접근 상실을 반영하고 재가입으로 기존 프로젝트 권한이 복구되지 않게 합니다. */
export function invalidateMockWorkspaceMembership(
    workspaceId: number, userId: number, projectChanges?: MockDepartureProjectChange[], invalidatedAt = Date.now()
) {
    const member = getMemberStore(workspaceId).find(item => item.userId === userId && item.status === 'ACTIVE');
    if (!member || !Number.isFinite(new Date(invalidatedAt).getTime()) || invalidatedAt <= (reactivatedAt.get(member) ?? 0)) return false;
    if (Array.isArray(projectChanges) && projectChanges.length > 0) {
        syncDepartureProjectChanges(workspaceId, member.workspaceMemberId, readWorkspaceMembers(workspaceId), projectChanges);
    }
    endMembership(workspaceId, member, 'REMOVED', new Date(invalidatedAt).toISOString());
    return true;
}

/** 프로필 설정 변경을 해당 계정의 기존 제작팀 멤버 정보에 반영합니다. */
export function updateMockWorkspaceMemberProfiles(user: AuthUser) {
    for (const members of Object.values(mockMembers)) {
        for (const member of members) {
            if (member.userId !== user.userId) continue;
            member.name = user.name;
            member.professionalRoles = [...user.roles];
        }
    }
}

/** 단일 멤버 복원도 같은 제작팀의 이름·이메일, 상태, 전문 역할 및 권한 필터를 거칩니다. */
function filterMembers(workspaceId: number, request: WorkspaceMemberPageRequest) {
    const keyword = request.keyword?.trim().toLocaleLowerCase() ?? '';
    const status = request.status ?? 'ACTIVE';
    const professionalRole = request.professionalRole ?? 'ALL';
    const workspaceRole = request.workspaceRole ?? 'ALL';

    return getMemberStore(workspaceId).filter(member => {
        if (request.workspaceMemberId !== undefined && request.workspaceMemberId !== member.workspaceMemberId) return false;
        const matchesKeyword = !keyword
            || member.name.toLocaleLowerCase().includes(keyword)
            || member.email.toLocaleLowerCase().includes(keyword);
        const matchesStatus = status === 'ALL' || member.status === status;
        const matchesProfessionalRole = professionalRole === 'ALL'
            || member.professionalRoles.includes(professionalRole);
        const matchesWorkspaceRole = workspaceRole === 'ALL'
            || member.workspaceRole === workspaceRole;

        return matchesKeyword
            && matchesStatus
            && matchesProfessionalRole
            && matchesWorkspaceRole;
    });
}

/** 온보딩에서 제작팀별 본인 멤버십을 확인하는 기존 배열 응답을 유지합니다. */
export async function getWorkspaceMembers(
    workspaceId: number,
    request: WorkspaceMemberListRequest = {}
): Promise<WorkspaceMemberListResponse> {
    await new Promise(resolve => setTimeout(resolve, 220));

    return {
        success: true,
        data: filterMembers(workspaceId, request).map(member => toWorkspaceMember(workspaceId, member))
    };
}

/** 제작팀 관리자에게 멤버 검색 결과를 ID 순으로 반환하고 선택한 정산 작업자의 개별 조회를 지원합니다. */
export async function getWorkspaceMemberPage(
    workspaceId: number,
    request: WorkspaceMemberPageRequest,
    actorUserId: number
): Promise<ApiResponse<WorkspaceListPage<WorkspaceMember>>> {
    await new Promise(resolve => setTimeout(resolve, 220));
    const actor = findActiveWorkspaceMemberByUserId(workspaceId, actorUserId);
    if (!actor || actor.workspaceRole === 'MEMBER') {
        return {
            success: false,
            errorCode: actor ? 'FORBIDDEN_WORKSPACE_ADMIN' : 'FORBIDDEN_WORKSPACE_ACCESS',
            message: '현재 제작팀의 멤버 목록을 조회할 권한이 없습니다.',
            errors: null
        };
    }

    const { status, workspaceRole, professionalRole, workspaceMemberId } = request;
    if (workspaceMemberId !== undefined && (!Number.isSafeInteger(workspaceMemberId) || workspaceMemberId < 1)) {
        return { success: false, errorCode: 'INVALID_INPUT_VALUE', message: '멤버 번호를 확인해 주세요.', errors: null };
    }
    if ((status !== undefined && !['ACTIVE', 'LEFT', 'REMOVED', 'ALL'].includes(status))
        || (workspaceRole !== undefined && !['OWNER', 'ADMIN', 'MEMBER', 'ALL'].includes(workspaceRole))
        || (professionalRole !== undefined && professionalRole !== 'ALL'
            && !PROFESSIONAL_ROLE_OPTIONS.some(role => role.value === professionalRole))) {
        return { success: false, errorCode: 'INVALID_FILTER_OPTION', message: '멤버 검색 조건을 확인해 주세요.', errors: null };
    }

    const members = filterMembers(workspaceId, request)
        .sort((left, right) => left.workspaceMemberId - right.workspaceMemberId);
    const response = workspaceListPage(members, request);
    if (!response.success) return response;
    return {
        success: true,
        data: {
            ...response.data,
            items: response.data.items.map(member => toWorkspaceMember(workspaceId, member))
        }
    };
}

/** 이메일 기준으로 재초대 가능 여부를 판단할 때 사용할 기존 멤버를 조회합니다. */
export function findMockWorkspaceMemberByEmail(
    workspaceId: number,
    email: string
) {
    const normalizedEmail = normalizeAccountEmail(email);
    return getMemberStore(workspaceId).find(
        member => normalizeAccountEmail(member.email) === normalizedEmail
    );
}

/**
 * 초대 수락 사용자를 기존 비활성 멤버 행으로 복구하거나 신규 MEMBER로 생성합니다.
 * ACTIVE 중복은 거부하고 재참여 시 권한과 이탈 시각을 설계 규칙대로 초기화합니다.
 */
export function activateMockWorkspaceMember(
    workspaceId: number,
    user: AuthUser,
    workspaceRole: WorkspaceRole = 'MEMBER'
): WorkspaceMemberResponse {
    const members = getMemberStore(workspaceId);
    const existingMember = findMockWorkspaceMemberByEmail(
        workspaceId,
        user.email
    );

    if (existingMember?.status === 'ACTIVE') {
        return {
            success: false,
            errorCode: 'WORKSPACE_MEMBER_ALREADY_ACTIVE',
            message: '이미 활동 중인 제작팀 멤버입니다.',
            errors: null
        };
    }

    if (existingMember) {
        if (!existingMember.leftAt) return invalidTransferredOwner;
        // 이탈 사실을 못 받은 탭도 이전 참여를 종료한 뒤 새 가입 기간을 시작할 수 있게 합니다.
        const changedAt = new Date().toISOString();
        const rejoin: RejoinChange = {
            kind: 'REJOINED', workspaceId, workspaceMemberId: existingMember.workspaceMemberId,
            actorUserId: user.userId, userId: user.userId, joinedAt: existingMember.joinedAt,
            leftAt: existingMember.leftAt, changedAt, projectChanges: departureChanges.get(existingMember) ?? []
        };
        const failure = publishMockWorkspaceMembershipChange(rejoin);
        if (failure) return failure;
        // 같은 계정의 최신 프로필을 반영하되 최초 참여일과 기존 작업 연결 행은 유지합니다.
        existingMember.userId = user.userId;
        existingMember.name = user.name;
        existingMember.professionalRoles = [...user.roles];
        reactivateMember(existingMember, changedAt);
        for (const refresh of rejoinListeners) refresh(rejoin);

        return {
            success: true,
            message: '기존 제작팀 멤버십을 다시 활성화했습니다.',
            data: toWorkspaceMember(workspaceId, existingMember)
        };
    }

    const member: StoredWorkspaceMember = {
        workspaceMemberId: nextWorkspaceMemberId,
        userId: user.userId,
        name: user.name,
        email: normalizeAccountEmail(user.email),
        professionalRoles: [...user.roles],
        workspaceRole,
        status: 'ACTIVE',
        joinedAt: new Date().toISOString(),
        leftAt: null
    };

    nextWorkspaceMemberId += 1;
    members.push(member);

    return {
        success: true,
        message: '제작팀 멤버십을 생성했습니다.',
        data: toWorkspaceMember(workspaceId, member)
    };
}

/** 초대 수락은 이전 제작팀 역할을 승계하지 않으며 이후의 명시적인 역할 변경만 허용합니다. */
function reactivateMember(member: StoredWorkspaceMember, changedAt: string) {
    member.workspaceRole = 'MEMBER';
    member.status = 'ACTIVE';
    member.leftAt = null;
    reactivatedAt.set(member, Date.parse(changedAt));
    departureChanges.delete(member);
}

const ROLE_CHANGE_KEY = 'yms-mock-workspace-role-change';
const MEMBERSHIP_CHANGE_KEY = 'yms-mock-workspace-membership-change';
type MembershipChange = {
    workspaceId: number;
    actorUserId: number;
    workspaceMemberId: number;
    userId: number;
    joinedAt: string;
} & (
    | { kind: 'ROLE'; workspaceRole: WorkspaceRole; changedAt: string }
    | { kind: 'REMOVED'; leftAt: string; projectChanges: MockDepartureProjectChange[] }
    | { kind: 'REJOINED'; leftAt: string; changedAt: string; projectChanges: MockDepartureProjectChange[] }
    | { kind: 'CREATED'; project: MockProjectCreation }
    | { kind: 'DELETED'; deletion: MockOwnedProjectDeletion }
    | { kind: 'STATE'; state: MockProjectState }
    | { kind: 'GROUP'; change: MockGroupChange; state?: MockProjectState }
    | { kind: 'PARTICIPATION'; change: MockParticipationChange }
    | { kind: 'VIDEO_LINK'; change: MockVideoLink }
    | { kind: 'VIDEO_UPDATE'; change: MockVideoUpdate }
    | { kind: 'TRANSFERRED'; transfer: MockOwnerTransfer; project?: MockProjectCreation }
);

/** 활성 가입 기간과 현재 관리 권한을 확인하고 일괄 추가 중 일부만 반영되는 것을 방지합니다. */
function receiveParticipation(workspaceId: number, actor: StoredWorkspaceMember, change: MockParticipationChange) {
    if (!change?.project || !Array.isArray(change.participants) || !change.participants.length
        || !['ADD', 'PERMISSION', 'REMOVE'].includes(change.action) || !['VIEW', 'EDIT'].includes(change.permission)
        || !(Date.parse(change.changedAt) > (reactivatedAt.get(actor) ?? 0))) return;
    const project = findSyncedProject(workspaceId, change.project);
    if (!project || project.archivedAt
        || (actor.workspaceRole === 'MEMBER' && actor.workspaceMemberId !== project.ownerWorkspaceMemberId)) return;
    const participants: StoredWorkspaceMember[] = [];
    for (const ref of change.participants) {
        const member = mockMembers[workspaceId].find(item => item.workspaceMemberId === ref?.workspaceMemberId
            && item.userId === ref.userId && item.joinedAt === ref.joinedAt && item.status === 'ACTIVE');
        if (!member || participants.includes(member) || member.workspaceMemberId === project.ownerWorkspaceMemberId
            || Date.parse(change.changedAt) <= (reactivatedAt.get(member) ?? 0)) return;
        const current = project.members.find(item => item.workspaceMemberId === member.workspaceMemberId);
        if (change.action === 'ADD' ? current?.active : !current?.active) return;
        const id = getProjectMemberId(project.projectId, member.workspaceMemberId);
        const last = readProjectMemberHistories(id).at(-1);
        if (last && Date.parse(last.changedAt) >= Date.parse(change.changedAt)) return;
        participants.push(member);
    }
    applyProjectParticipation(project, change, participants, actor, 'remote');
}

// 열린 탭에서만 누락된 변경을 복구합니다. 마지막 탭을 닫으면 Mock 데이터와 함께 폐기합니다.
const workspaceSignals = new Map<string, number>();
type RejoinChange = Extract<MembershipChange, { kind: 'REJOINED' }>;
const rejoinListeners = new Set<(change: RejoinChange) => void>();

/** 다른 탭에 확정할 변경을 먼저 알립니다. 저장에 실패하면 송신 탭도 변경을 확정하지 않습니다. */
export function publishMockWorkspaceMembershipChange(change: MembershipChange): ApiFailureResponse | null {
    if (typeof window === 'undefined') return null;
    try {
        const raw = JSON.stringify(change);
        const key = change.kind === 'ROLE' ? ROLE_CHANGE_KEY : MEMBERSHIP_CHANGE_KEY;
        window.localStorage.setItem(key, raw);
        window.localStorage.removeItem(key);
        workspaceSignals.set(raw, change.workspaceId);
        return null;
    } catch {
        return { success: false, errorCode: 'INTERNAL_SERVER_ERROR', message: '제작팀 변경을 동기화하지 못했습니다. 다시 시도해 주세요.', errors: null };
    }
}

type AccessLoss = Pick<StoredWorkspaceMember, 'workspaceMemberId' | 'joinedAt' | 'status' | 'leftAt'> & {
    workspaceId: number;
    projectChanges: MockDepartureProjectChange[];
};

/** 이탈 이후의 제작팀 변경은 전달하지 않고 이탈 시점에 확정한 소유권 처리만 함께 보냅니다. */
function readAccessLosses(userId: number): AccessLoss[] {
    return Object.entries(mockMembers).flatMap(([id, members]) => {
        const member = members.find(item => item.userId === userId);
        if (!member || member.status === 'ACTIVE' || !member.leftAt) return [];
        const { workspaceMemberId, joinedAt, status, leftAt } = member;
        return [{ workspaceId: Number(id), workspaceMemberId, joinedAt, status, leftAt,
            projectChanges: departureChanges.get(member) ?? [] }];
    });
}

/** 초기 데이터의 소속만 종료하고 재가입 뒤 도착한 과거 응답은 무시합니다. */
function restoreAccessLoss(userId: number, loss: AccessLoss) {
    if (!loss?.leftAt || (loss.status !== 'REMOVED' && loss.status !== 'LEFT')) return false;
    const member = mockMembers[loss.workspaceId]?.find(item => item.userId === userId
        && item.workspaceMemberId === loss.workspaceMemberId && item.joinedAt === loss.joinedAt);
    if (!member || !(Date.parse(loss.leftAt) > (reactivatedAt.get(member) ?? 0))
        || (member.leftAt && Date.parse(member.leftAt) >= Date.parse(loss.leftAt))) return false;
    const wasActive = member.status === 'ACTIVE';
    if (Array.isArray(loss.projectChanges)) {
        syncDepartureProjectChanges(loss.workspaceId, member.workspaceMemberId, readWorkspaceMembers(loss.workspaceId), loss.projectChanges);
    }
    endMembership(loss.workspaceId, member, loss.status, loss.leftAt);
    return wasActive;
}

/** 비활성 기간에는 보내지 않았던 후속 대표 상태와 그룹 배정을 재가입이 확인된 탭에만 전달합니다. */
function readRejoinedProjects(userId: number) {
    return Object.entries(mockMembers).flatMap(([id, members]) => {
        const member = members.find(item => item.userId === userId && item.status === 'ACTIVE');
        const since = member && reactivatedAt.get(member);
        if (!since) return [];
        const workspaceId = Number(id);
        return [{
            workspaceId, since, projects: readDepartureProjectChanges(workspaceId, userId),
            groups: readRejoinedGroupChanges(workspaceId)
        }];
    });
}

/** 다른 가입 기간의 응답이나 이미 처리한 이전·삭제·그룹 변경을 반복 적용하지 않습니다. */
function syncRejoinedProjects(userId: number, snapshot: ReturnType<typeof readRejoinedProjects>[number]) {
    const member = mockMembers[snapshot?.workspaceId]?.find(item => item.userId === userId && item.status === 'ACTIVE');
    if (!member || !snapshot.since || reactivatedAt.get(member) !== snapshot.since
        || !Array.isArray(snapshot.projects) || !Array.isArray(snapshot.groups)) return;
    const { workspaceId } = snapshot;
    syncDepartureProjectChanges(workspaceId, member.workspaceMemberId, readWorkspaceMembers(workspaceId), snapshot.projects);
    for (const group of snapshot.groups) planGroupChange(workspaceId, group, 'remote')?.();
}

/** 이전 참여는 종료하되, 재가입 이후의 이탈이나 더 최근 가입 기간을 과거 신호로 덮지 않습니다. */
function receiveRejoin(target: StoredWorkspaceMember, change: RejoinChange) {
    const { workspaceId, workspaceMemberId, leftAt, changedAt } = change;
    const joined = Date.parse(changedAt);
    const left = Date.parse(leftAt);
    // 선택 해제 알림은 실제 탈퇴보다 늦게 발행되므로 탈퇴 시각끼리 일치할 필요는 없습니다.
    if (change.actorUserId !== target.userId || !Array.isArray(change.projectChanges)
        || !(joined >= left && left > (reactivatedAt.get(target) ?? 0))
        || (target.leftAt && Date.parse(target.leftAt) > joined)) return false;
    syncDepartureProjectChanges(workspaceId, workspaceMemberId, readWorkspaceMembers(workspaceId), change.projectChanges);
    if (target.status === 'ACTIVE') deactivateProjectMemberships(workspaceId, workspaceMemberId, 'SYSTEM', null, leftAt);
    reactivateMember(target, changedAt);
    return true;
}

/** 다른 탭에서 확정된 멤버 권한과 프로젝트 변경을 발행 순서대로 한 번씩 반영합니다. */
export function subscribeMockWorkspaceMembershipChanges(
    userId: number, onRemoved: (workspaceId: number) => void, onRejoined?: (workspaceId: number) => void
) {
    const channel = window.BroadcastChannel && new window.BroadcastChannel(MEMBERSHIP_CHANGE_KEY);
    const nextRequestId = () => crypto.getRandomValues(new Uint32Array(4)).join('-');
    let requestId = nextRequestId();
    const requestReplay = (rejoin?: RejoinChange) => channel?.postMessage({ kind: 'REQUEST', requestId, userId, rejoin });
    const replay = channel && trackMembershipReplay(userId, requestReplay);
    const refreshAfterRejoin = (change: RejoinChange) => {
        if (change.userId !== userId) return;
        requestId = nextRequestId();
        replay?.restart();
        requestReplay(change);
    };
    const pendingDeletes = new Set<string>();
    const apply = (raw: string, replayedLosses?: Set<number>) => {
        if (workspaceSignals.has(raw)) return;
        let change: MembershipChange;
        try {
            change = JSON.parse(raw);
        } catch {
            return;
        }
        if (!Number.isSafeInteger(change?.workspaceId) || change.workspaceId <= 0) return;
        const { workspaceId, workspaceMemberId } = change;
        const members = mockMembers[workspaceId];
        const ownRejoin = change.kind === 'REJOINED' && change.userId === userId;
        if (!members || (!ownRejoin && !members.some(item => item.userId === userId && item.status === 'ACTIVE'))) return;

        if (change.kind === 'ROLE') {
            receiveRoleChange(userId, change, raw);
            return;
        }
        const target = members.find(item => item.workspaceMemberId === workspaceMemberId && item.userId === change.userId);
        // 같은 번호의 신규 멤버와 재가입 전 멤버에게 보낸 알림을 각각 구분합니다.
        if (!target || target.joinedAt !== change.joinedAt) return;
        if (change.kind === 'REJOINED') {
            if (!receiveRejoin(target, change)) return;
            workspaceSignals.set(raw, workspaceId);
            if (ownRejoin && !replayedLosses) {
                refreshAfterRejoin(change);
                onRejoined?.(workspaceId);
            }
            return;
        }
        const actor = members.find(item => item.userId === change.actorUserId && item.status === 'ACTIVE');
        if (!actor || target.status !== 'ACTIVE') return;
        if (change.kind === 'DELETED') {
            const deletion = change.deletion;
            if (deletion?.kind !== 'DELETED' || deletion.ownerAtDeletion !== workspaceMemberId
                || (actor !== target && actor.workspaceRole === 'MEMBER')) return;
            syncDepartureProjectChanges(workspaceId, workspaceMemberId, readWorkspaceMembers(workspaceId), [deletion]);
            if (findSyncedProject(workspaceId, deletion)) {
                // 대표 변경 알림이 누락되면 삭제를 처리 완료로 기록하지 않고 선행 변경을 한 번 요청합니다.
                if (!pendingDeletes.has(raw)) {
                    pendingDeletes.add(raw);
                    requestReplay();
                }
                return;
            }
            pendingDeletes.delete(raw);
            workspaceSignals.set(raw, workspaceId);
            return;
        }
        const activeSince = reactivatedAt.get(target) ?? 0;
        if (change.kind === 'GROUP') {
            if (actor !== target || actor.workspaceRole === 'MEMBER' || !(Date.parse(change.change?.changedAt) > activeSince)) return;
            // 프로젝트 수정에서 그룹과 제작 상태를 함께 변경하면 두 값을 같은 알림으로 저장합니다.
            if (change.state && (!validProjectState(change.state) || change.state.updatedAt !== change.change.changedAt
                || change.change.action !== 'ASSIGN' || change.change.projects?.length !== 1
                || change.change.projects[0]?.projectId !== change.state.projectId
                || change.change.projects[0]?.creationId !== change.state.creationId)) return;
            const applyGroup = planGroupChange(workspaceId, change.change, 'remote');
            if (!applyGroup) return;
            applyGroup();
            if (change.state) syncProjectState(workspaceId, change.state, actor);
            workspaceSignals.set(raw, workspaceId);
            return;
        }
        if (change.kind === 'VIDEO_UPDATE') {
            // 선행 연결을 복구한 뒤 같은 대표 변경을 다시 받을 수 있어야 합니다.
            if (actor === target && Date.parse(change.change?.changedAt) > activeSince
                && receiveVideoUpdate(workspaceId, actor, change.change)) {
                workspaceSignals.set(raw, workspaceId);
            }
            return;
        }
        if (change.kind === 'VIDEO_LINK') {
            const link = change.change;
            if (actor !== target || !link?.anchor || !link.target) return;
            const anchor = findSyncedProject(workspaceId, link.anchor);
            const destination = findSyncedProject(workspaceId, link.target);
            if (!anchor || !destination || anchor.archivedAt || destination.archivedAt) return;
            if (actor.workspaceRole === 'MEMBER') {
                const canEdit = (id: number) => {
                    const project = readProject(workspaceId, id);
                    return project && !project.archivedAt && project.members.some(item => item.active
                        && item.workspaceMemberId === actor.workspaceMemberId && item.permission === 'EDIT');
                };
                const content = anchor.videoContents.find(item => item.videoContentId === link.videoContentId);
                if (!anchor.members.some(item => item.active && item.workspaceMemberId === actor.workspaceMemberId)
                    || !canEdit(destination.projectId) || !content?.connectedProjectIds.some(canEdit)) return;
            }
            applyVideoLink(anchor, destination, link, 'remote');
            workspaceSignals.set(raw, workspaceId);
            return;
        }
        workspaceSignals.set(raw, workspaceId);
        if (change.kind === 'PARTICIPATION') {
            if (actor === target) receiveParticipation(workspaceId, actor, change.change);
            return;
        }
        if (change.kind === 'CREATED') {
            const project = change.project;
            if (actor !== target || !validProjectSnapshot(project) || hasProjectCreation(project.creationId)
                || Date.parse(project.createdAt) <= activeSince
                || (project.projectGroupId !== null && actor.workspaceRole === 'MEMBER')
                || !['LONG', 'SHORTS'].includes(project.videoType) || !['PLANNING', 'EDITING'].includes(project.status)) return;
            insertProject(workspaceId, project, target, undefined, 'remote');
            return;
        }
        if (change.kind === 'STATE') {
            if (actor === target && Date.parse(change.state?.updatedAt) > activeSince) {
                syncProjectState(workspaceId, change.state, actor);
            }
            return;
        }
        if (change.kind === 'TRANSFERRED') {
            const transfer = change.transfer;
            if (transfer?.kind !== 'TRANSFERRED' || !validProjectState(transfer) || !Array.isArray(transfer.transfers)) return;
            // 현재 요청의 처리 권한은 마지막 이전에만 적용합니다. 이전 단계의 처리자는 이미 역할이 바뀌었을 수 있습니다.
            const last = transfer.transfers.at(-1);
            if (!last || last.changedByWorkspaceMemberId !== actor.workspaceMemberId
                || last.fromProjectMemberId !== getProjectMemberId(transfer.projectId, workspaceMemberId)
                || !(Date.parse(last.changedAt) > activeSince)
                || (actor !== target && actor.workspaceRole === 'MEMBER')) return;
            const owner = members.find(item => item.userId === transfer.ownerUserId && item.status === 'ACTIVE');
            if (!owner || Date.parse(last.changedAt) <= (reactivatedAt.get(owner) ?? 0)
                || last.toProjectMemberId !== getProjectMemberId(transfer.projectId, owner.workspaceMemberId)) return;
            if (transfer.creationId && !hasProjectCreation(transfer.creationId)) {
                const initial = members.find(item => getProjectMemberId(transfer.projectId, item.workspaceMemberId)
                    === transfer.transfers[0]?.fromProjectMemberId);
                const { project } = change;
                if (!initial || !project || !validProjectSnapshot(project) || project.creationId !== transfer.creationId
                    || project.createdAt !== transfer.createdAt) return;
                insertProject(workspaceId, project, initial, transfer, 'remote');
            }
            syncDepartureProjectChanges(workspaceId, workspaceMemberId, readWorkspaceMembers(workspaceId), [transfer]);
            return;
        }
        if (change.kind !== 'REMOVED' || !Array.isArray(change.projectChanges)
            || typeof change.leftAt !== 'string' || !(Date.parse(change.leftAt) > activeSince)
            || !canRemoveMember(actor, target)) return;

        syncDepartureProjectChanges(workspaceId, workspaceMemberId, readWorkspaceMembers(workspaceId), change.projectChanges);
        if (countOwnedProjects(workspaceId, workspaceMemberId)) return;
        endMembership(workspaceId, target, 'REMOVED', change.leftAt, actor);
        if (target.userId === userId) {
            if (replayedLosses) replayedLosses.add(workspaceId);
            else onRemoved(workspaceId);
        }
    };
    const receive = (event: StorageEvent) => {
        if ((event.key !== MEMBERSHIP_CHANGE_KEY && event.key !== ROLE_CHANGE_KEY) || !event.newValue) return;
        apply(event.newValue);
        for (const pending of pendingDeletes) if (pending !== event.newValue) apply(pending);
    };
    window.addEventListener('storage', receive);

    // storage는 구독 전 알림을 재생하지 않습니다. 늦게 연 탭은 먼저 열린 탭에 같은 제작팀의 확정 순서를 요청합니다.
    if (channel) {
        rejoinListeners.add(refreshAfterRejoin);
        channel.onmessage = ({ data }) => {
            if (data?.kind === 'REQUEST' && typeof data.requestId === 'string') {
                // BroadcastChannel 요청이 storage보다 먼저 와도 동일한 재가입 검증을 거친 뒤 응답합니다.
                if (data.rejoin?.kind === 'REJOINED' && data.rejoin.userId === data.userId) apply(JSON.stringify(data.rejoin));
                const losses = readAccessLosses(data.userId);
                const events = [...workspaceSignals].filter(([, id]) =>
                    mockMembers[id]?.some(member => member.status === 'ACTIVE' && member.userId === data.userId)
                ).map(([raw]) => raw);
                channel.postMessage({ kind: 'REPLAY', requestId: data.requestId, peerId: replay?.tabId,
                    userId: data.userId, losses, events, rejoined: readRejoinedProjects(data.userId) });
            } else if (data?.kind === 'REPLAY' && data.requestId === requestId && data.userId === userId
                && Array.isArray(data.events) && Array.isArray(data.losses)) {
                // 과거 제외 뒤 복구된 멤버의 현재 팀 선택은 지우지 않습니다.
                const lost = new Set<number>();
                for (const loss of data.losses) if (restoreAccessLoss(userId, loss)) lost.add(loss.workspaceId);
                for (const raw of data.events) if (typeof raw === 'string') apply(raw, lost);
                if (Array.isArray(data.rejoined)) {
                    for (const item of data.rejoined) syncRejoinedProjects(userId, item);
                }
                for (const id of lost) {
                    if (!mockMembers[id].some(item => item.userId === userId && item.status === 'ACTIVE')) onRemoved(id);
                }
                for (const pending of pendingDeletes) apply(pending);
                replay?.confirm(data.peerId);
            }
        };
        requestReplay();
    }
    return () => {
        rejoinListeners.delete(refreshAfterRejoin);
        replay?.close();
        channel?.close();
        window.removeEventListener('storage', receive);
    };
}

type RoleChange = Extract<MembershipChange, { kind: 'ROLE' }>;
const roleListeners = new Set<(change: RoleChange) => void>();
const roleChangedAt = new WeakMap<StoredWorkspaceMember, number>();

/** 실시간 알림과 새 탭 복구에 같은 소유자·가입 기간 검사를 적용합니다. */
function receiveRoleChange(userId: number, change: RoleChange, raw: string) {
    if (workspaceSignals.has(raw) || change?.kind !== 'ROLE'
        || !Number.isSafeInteger(change.workspaceId) || change.workspaceId <= 0
        || !['OWNER', 'ADMIN', 'MEMBER'].includes(change.workspaceRole)) return;
    const { workspaceId, workspaceMemberId, workspaceRole, actorUserId } = change;
    const members = mockMembers[workspaceId];
    if (!members?.some(item => item.userId === userId && item.status === 'ACTIVE')) return;
    const member = members.find(item => item.userId === change.userId && item.workspaceMemberId === workspaceMemberId);
    const changedAt = Date.parse(change.changedAt);
    if (!member || member.joinedAt !== change.joinedAt
        || !(changedAt > Math.max(reactivatedAt.get(member) ?? 0, roleChangedAt.get(member) ?? 0))) return;
    const previous = member.workspaceRole;
    const result = applyWorkspaceMemberRole(workspaceId, workspaceMemberId, workspaceRole, actorUserId, 'remote');
    if (!result.success) return;
    roleChangedAt.set(member, changedAt);
    workspaceSignals.set(raw, workspaceId);
    if (previous !== workspaceRole) for (const notify of roleListeners) notify(change);
}

/**
 * 로그인 사용자의 역할 변경을 현재 탭과 이미 열린 다른 탭에서 구독합니다.
 * 수신 탭도 동일한 ACTIVE 멤버와 변경 권한을 검증하고, 반영한 변경은 재전송하지 않습니다.
 */
export function subscribeMockWorkspaceRoleChanges(
    userId: number,
    onChange: (workspaceId: number, role: WorkspaceRole) => void
) {
    const notify = (change: RoleChange) => {
        if (change.userId === userId) onChange(change.workspaceId, change.workspaceRole);
    };
    const receive = (event: StorageEvent) => {
        if (event.key !== ROLE_CHANGE_KEY || !event.newValue) return;

        let change: RoleChange;
        try {
            change = JSON.parse(event.newValue);
        } catch {
            return;
        }

        receiveRoleChange(userId, change, event.newValue);
    };

    roleListeners.add(notify);
    window.addEventListener('storage', receive);
    return () => {
        roleListeners.delete(notify);
        window.removeEventListener('storage', receive);
    };
}

/** 다른 탭의 변경으로 화면에서 확인한 권한이 만료된 경우에만 사용하는 Mock 내부 결과입니다. */
const roleChanged = {
    success: false,
    errorCode: 'WORKSPACE_MEMBER_ROLE_CHANGED',
    message: '요청을 적용하지 않았습니다. 목록에서 최신 권한을 확인한 뒤 다시 시도해 주세요.',
    errors: null
} as const;

/**
 * 성공한 권한 변경만 화면과 다른 탭에 알립니다.
 * @param reviewedRole 모달에서 확인한 권한. REST 요청에 포함하지 않는 Mock의 동시성 검사 값입니다.
 */
export async function updateWorkspaceMemberRole(
    workspaceId: number,
    workspaceMemberId: number,
    workspaceRole: WorkspaceRole,
    actorUserId: number,
    reviewedRole?: WorkspaceRole
): Promise<WorkspaceMemberResponse> {
    return withWorkspaceMutation(workspaceId, 300, () =>
        applyWorkspaceMemberRole(workspaceId, workspaceMemberId, workspaceRole, actorUserId, 'local', reviewedRole));
}

/** OWNER만 멤버 권한을 바꾸며 마지막 ACTIVE OWNER의 강등을 차단합니다. */
function applyWorkspaceMemberRole(
    workspaceId: number,
    workspaceMemberId: number,
    workspaceRole: WorkspaceRole,
    actorUserId: number,
    source: 'local' | 'remote',
    reviewedRole?: WorkspaceRole
): WorkspaceMemberResponse {
    const members = getMemberStore(workspaceId);
    const actor = members.find(member => member.userId === actorUserId);
    const target = members.find(
        member => member.workspaceMemberId === workspaceMemberId
    );

    if (!actor || actor.status !== 'ACTIVE' || actor.workspaceRole !== 'OWNER') {
        return {
            success: false,
            errorCode: 'WORKSPACE_ROLE_CHANGE_FORBIDDEN',
            message: '소유자만 제작팀 권한을 변경할 수 있습니다.',
            errors: null
        };
    }

    if (!target || target.status !== 'ACTIVE') {
        return {
            success: false,
            errorCode: 'WORKSPACE_MEMBER_NOT_ACTIVE',
            message: '활동 중인 멤버를 찾을 수 없습니다.',
            errors: null
        };
    }

    // 확인을 마친 뒤 다른 탭에서 OWNER가 됐다면 일반 권한 변경으로 강등하지 않습니다.
    if (reviewedRole !== undefined && target.workspaceRole !== reviewedRole) return roleChanged;

    const activeOwnerCount = members.filter(member => (
        member.status === 'ACTIVE' && member.workspaceRole === 'OWNER'
    )).length;

    if (
        target.workspaceRole === 'OWNER'
        && workspaceRole !== 'OWNER'
        && activeOwnerCount <= 1
    ) {
        return {
            success: false,
            errorCode: 'LAST_WORKSPACE_OWNER',
            message: '제작팀에는 활동 중인 소유자가 한 명 이상 필요합니다.',
            errors: null
        };
    }

    if (source === 'local') {
        const change: RoleChange = {
            kind: 'ROLE', workspaceId, workspaceMemberId, workspaceRole, actorUserId, userId: target.userId,
            joinedAt: target.joinedAt, changedAt: new Date().toISOString()
        };
        const failure = publishMockWorkspaceMembershipChange(change);
        if (failure) return failure;
        roleChangedAt.set(target, Date.parse(change.changedAt));
        target.workspaceRole = workspaceRole;
        for (const notify of roleListeners) notify(change);
    } else {
        target.workspaceRole = workspaceRole;
    }

    return {
        success: true,
        message: `${target.name} 님의 권한을 변경했습니다.`,
        data: toWorkspaceMember(workspaceId, target)
    };
}

/** 송수신 탭에서 동일한 자기 제외 금지와 관리자별 대상 범위를 적용합니다. */
function canRemoveMember(actor: StoredWorkspaceMember, target: StoredWorkspaceMember) {
    return actor !== target && (actor.workspaceRole === 'OWNER'
        || (actor.workspaceRole === 'ADMIN' && target.workspaceRole === 'MEMBER'));
}

/** 이탈 당시 소유권 처리 결과를 보존하고 같은 시각에 프로젝트 참여도 종료합니다. */
function endMembership(
    workspaceId: number, target: StoredWorkspaceMember, status: 'LEFT' | 'REMOVED', leftAt: string, actor?: StoredWorkspaceMember
) {
    departureChanges.set(target, readDepartureProjectChanges(workspaceId, target.userId));
    target.status = status;
    target.leftAt = leftAt;
    deactivateProjectMemberships(workspaceId, target.workspaceMemberId, actor?.name, actor?.workspaceMemberId, leftAt);
}

/**
 * OWNER는 자신을 제외한 멤버를, ADMIN은 일반 MEMBER만 제작팀에서 제외합니다.
 * 제외는 이력을 보존하도록 REMOVED 상태와 처리 시각만 갱신합니다.
 * @param reviewedRole 제외 모달에서 확인한 권한. Mock의 변경 큐 안에서만 대조합니다.
 */
export async function removeWorkspaceMember(
    workspaceId: number,
    workspaceMemberId: number,
    actorUserId: number,
    reviewedRole?: WorkspaceRole
): Promise<WorkspaceMemberResponse> {
    return withWorkspaceMutation(workspaceId, 300, () => {
        const members = getMemberStore(workspaceId);
        const actor = members.find(member => member.userId === actorUserId);
        const target = members.find(member => member.workspaceMemberId === workspaceMemberId);

        // 큐 진입 후 최신 Workspace Member와 Project Owner 상태를 다시 검증합니다.
        if (!actor || actor.status !== 'ACTIVE' || actor.workspaceRole === 'MEMBER') return { success: false, errorCode: 'WORKSPACE_MEMBER_REMOVE_FORBIDDEN', message: '멤버를 제외할 권한이 없습니다.', errors: null };
        if (!target || target.status !== 'ACTIVE') return { success: false, errorCode: 'WORKSPACE_MEMBER_NOT_ACTIVE', message: '활동 중인 멤버를 찾을 수 없습니다.', errors: null };
        if (target.userId === actorUserId) return { success: false, errorCode: 'SELF_REMOVE_NOT_ALLOWED', message: '자기 자신은 제작팀에서 제외할 수 없습니다.', errors: null };
        if (reviewedRole !== undefined && target.workspaceRole !== reviewedRole) return roleChanged;
        if (!canRemoveMember(actor, target)) return { success: false, errorCode: 'ADMIN_TARGET_FORBIDDEN', message: '관리자는 일반 멤버만 제외할 수 있습니다.', errors: null };
        if (countOwnedProjects(workspaceId, target.workspaceMemberId) > 0) return { success: false, errorCode: 'PROJECT_OWNERSHIP_TRANSFER_REQUIRED', message: '소유 중인 프로젝트의 소유자를 먼저 변경해 주세요.', errors: null };

        if (!hasValidTransferredOwners(workspaceId, workspaceMemberId, members)) return invalidTransferredOwner;
        const leftAt = new Date().toISOString();
        const failure = publishMockWorkspaceMembershipChange({
            kind: 'REMOVED', workspaceId, workspaceMemberId, actorUserId, userId: target.userId,
            joinedAt: target.joinedAt, leftAt, projectChanges: readDepartureProjectChanges(workspaceId, target.userId)
        });
        if (failure) return failure;
        endMembership(workspaceId, target, 'REMOVED', leftAt, actor);
        return { success: true, message: `${target.name} 님을 제작팀에서 제외했습니다.`, data: toWorkspaceMember(workspaceId, target) };
    });
}

/** OWNER·ADMIN의 대상 범위와 자기 조회 규칙을 같은 조건으로 판정합니다. */
function canInspectDepartureImpact(
    actor: StoredWorkspaceMember,
    target: StoredWorkspaceMember
) {
    if (actor.userId === target.userId) {
        return true;
    }

    if (actor.workspaceRole === 'OWNER') {
        return true;
    }

    return actor.workspaceRole === 'ADMIN' && target.workspaceRole === 'MEMBER';
}

/** 최신 멤버·Project 저장소를 기준으로 제작팀 이탈의 차단 사유와 영향을 계산합니다. */
function createDepartureImpact(
    workspaceId: number,
    target: StoredWorkspaceMember
): WorkspaceDepartureImpact {
    const members = getMemberStore(workspaceId);
    const activeMemberIds = new Set(
        members
            .filter(member => member.status === 'ACTIVE')
            .map(member => member.workspaceMemberId)
    );
    const activeOwnerCount = members.filter(member => (
        member.status === 'ACTIVE' && member.workspaceRole === 'OWNER'
    )).length;
    const projectImpact = readWorkspaceDepartureProjectImpact(
        workspaceId,
        target.workspaceMemberId,
        activeMemberIds
    );

    return {
        workspaceMemberId: target.workspaceMemberId,
        isLastActiveOwner: target.workspaceRole === 'OWNER'
            && activeOwnerCount <= 1,
        ...projectImpact
    };
}

/** 자기 자신 또는 제외 권한이 있는 관리자가 제작팀 이탈 영향을 미리 조회합니다. */
export async function getWorkspaceMemberDepartureImpact(
    workspaceId: number,
    workspaceMemberId: number,
    actorUserId: number
): Promise<WorkspaceDepartureImpactResponse> {
    await new Promise(resolve => setTimeout(resolve, 220));

    const members = getMemberStore(workspaceId);
    const actor = members.find(member => (
        member.userId === actorUserId && member.status === 'ACTIVE'
    ));
    const target = members.find(member => (
        member.workspaceMemberId === workspaceMemberId
        && member.status === 'ACTIVE'
    ));

    if (!actor || !target || !canInspectDepartureImpact(actor, target)) {
        return {
            success: false,
            errorCode: 'WORKSPACE_DEPARTURE_IMPACT_FORBIDDEN',
            message: '제작팀 이탈 영향을 확인할 권한이 없습니다.',
            errors: null
        };
    }

    return { success: true, data: createDepartureImpact(workspaceId, target) };
}

const invalidTransferredOwner: ApiFailureResponse = {
    success: false, errorCode: 'PROJECT_MEMBER_STATE_CHANGED',
    message: '이전한 프로젝트의 소유자 상태가 변경되었습니다. 참여자를 확인한 뒤 다시 시도해 주세요.', errors: null
};

/** 현재 사용자가 제작팀을 나가며 마지막 OWNER와 Project 소유권을 최종 재검증합니다. */
export async function leaveWorkspace(
    workspaceId: number,
    actorUserId: number
): Promise<WorkspaceMemberResponse> {
    return withWorkspaceMutation(workspaceId, 300, () => {
        const members = getMemberStore(workspaceId);
        const target = members.find(member => (
            member.userId === actorUserId && member.status === 'ACTIVE'
        ));

        if (!target) {
            return { success: false, errorCode: 'WORKSPACE_MEMBER_NOT_ACTIVE', message: '활동 중인 제작팀 멤버십을 찾을 수 없습니다.', errors: null };
        }

        const impact = createDepartureImpact(workspaceId, target);
        if (impact.isLastActiveOwner) {
            return { success: false, errorCode: 'LAST_OWNER_REQUIRED', message: '마지막 소유자는 제작팀을 나갈 수 없습니다.', errors: null };
        }
        if (impact.ownedProjects.length > 0) {
            return { success: false, errorCode: 'PROJECT_OWNERSHIP_TRANSFER_REQUIRED', message: '소유 중인 프로젝트의 소유자를 먼저 변경해 주세요.', errors: null };
        }
        if (!hasValidTransferredOwners(workspaceId, target.workspaceMemberId, members)) return invalidTransferredOwner;

        // 이탈 이력을 보존하고 연결된 Project 참여도 동일한 멤버 ID로 종료합니다.
        endMembership(workspaceId, target, 'LEFT', new Date().toISOString(), target);

        return {
            success: true,
            message: '제작팀에서 나왔습니다.',
            data: toWorkspaceMember(workspaceId, target)
        };
    });
}
