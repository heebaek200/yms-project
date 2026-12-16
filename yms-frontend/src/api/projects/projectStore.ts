import { readProjectDirectAmounts } from '../finance/financialStore';
import type {
    PrimaryProjectHistory,
    ProjectDetail,
    ProjectMemberAuditEvent,
    ProjectMemberPermission
} from '../../types/project';
import type { WorkspaceMember } from '../../types/workspaceSettings';
import { holdMockTabLock } from '../workspaces/workspaceMutationQueue';

let nextProjectId = 33;
export type DeletedProjectFinance = Pick<
    ProjectDetail,
    | 'projectId'
    | 'workspaceId'
    | 'title'
    | 'channelId'
    | 'channelName'
    | 'projectGroupId'
    | 'status'
    | 'archivedAt'
    | 'workerAmount'
    | 'videoContents'
>;
// 삭제된 대표의 탭 간 식별자와 변경 이력에 필요한 그룹명은 내부에만 보존합니다.
let deletedProjectFinance: (DeletedProjectFinance & {
    identity: ProjectIdentity; projectGroupName: string | null
})[] = [];

// 프로젝트·프로젝트 그룹·멤버 제외 검증이 같은 Mock 데이터를 사용하도록 한 저장소에서 관리합니다.
let projects: ProjectDetail[] = [
    {
        projectId: 11, workspaceId: 1, title: '카메라 롱폼 리뷰', content: '신제품 카메라의 실제 촬영 결과를 리뷰합니다.',
        channelId: 1, channelName: 'YMS 메인 채널', projectGroupId: 1, projectGroupName: '신제품 카메라 협찬', videoType: 'LONG', status: 'REVIEW',
        ownerWorkspaceMemberId: 101, ownerName: '테스트 사용자', dueDate: '2026-10-22', plannedUploadDate: '2026-10-25',
        archivedAt: null, updatedAt: '2026-10-19T14:10:00+09:00', taskCount: 4, completedTaskCount: 3, isParticipant: true,
        workerAmount: '1200000.00', directExpenseAmount: '0.00', directRevenueAmount: '0.00',
        members: [{ workspaceMemberId: 101, userId: 24601, name: '테스트 사용자', permission: 'EDIT', active: true, isOwner: true }, { workspaceMemberId: 104, userId: 24604, name: '이편집', permission: 'EDIT', active: true, isOwner: false }, { workspaceMemberId: 103, userId: 24603, name: '김관리', permission: 'VIEW', active: false, isOwner: false }],
        statusHistory: [{ status: 'PLANNING', changedAt: '2026-09-01T09:00:00+09:00', changedByName: '테스트 사용자' }, { status: 'REVIEW', changedAt: '2026-10-19T14:10:00+09:00', changedByName: '테스트 사용자' }],
        videoContents: [{
            videoContentId: 101, title: '카메라 롱폼 리뷰 완성본', videoType: 'LONG', primaryProjectId: 11, connectedProjectIds: [11], version: 0, primaryProjectHistory: [{ fromProjectId: null, toProjectId: 11, fromProjectName: null, toProjectName: '카메라 롱폼 리뷰', fromProjectGroupId: null, toProjectGroupId: 1, fromProjectGroupName: null, toProjectGroupName: '신제품 카메라 협찬', changedByName: '테스트 사용자', changedAt: '2026-10-01T17:00:00+09:00', reasonType: 'CONNECTION_CORRECTION', reason: '콘텐츠 생성' }],
            currentPerformance: { viewCount: 50000, likeCount: 3200, commentCount: 180, estimatedRevenue: '150000.00', completeness: 'COMPLETE', includedPublicationCount: 1, missingPublicationCount: 0 },
            cumulativePerformance: { viewCount: 170000, likeCount: 11100, commentCount: 590, estimatedRevenue: '480000.00', completeness: 'COMPLETE', includedPublicationCount: 3, missingPublicationCount: 0 },
            publications: [
                { publicationId: 1000, channelId: 1, channelName: 'YMS 메인 채널', youtubeVideoId: 'a7Kx_9Qm2Lp', youtubeVideoUrl: 'https://www.youtube.com/watch?v=a7Kx_9Qm2Lp', lifecycleStatus: 'REMOVED', removalReason: 'UNAVAILABLE', supersededByPublicationId: null, revenueOption: 'CUSTOM', appliedRate: '2.50', publishedAt: '2026-09-20T18:00:00+09:00', createdAt: '2026-09-20T18:00:00+09:00', version: 0, performance: { viewCount: 20000, likeCount: 1200, commentCount: 60, syncStatus: 'SUCCESS', lastAttemptedAt: '2026-09-28T13:00:00+09:00', lastSuccessAt: '2026-09-28T13:00:00+09:00', lastErrorMessage: null }, statusHistory: [{ fromStatus: null, toStatus: 'CURRENT', fromRemovalReason: null, toRemovalReason: null, relatedPublicationId: null, changedByName: '테스트 사용자', changedAt: '2026-09-20T18:00:00+09:00', reason: '최초 게시' }, { fromStatus: 'CURRENT', toStatus: 'REMOVED', fromRemovalReason: null, toRemovalReason: 'UNAVAILABLE', relatedPublicationId: null, changedByName: '테스트 사용자', changedAt: '2026-09-29T09:00:00+09:00', reason: '외부 게시 종료' }] },
                { publicationId: 1001, channelId: 1, channelName: 'YMS 메인 채널', youtubeVideoId: 'V3n-pR8zX1c', youtubeVideoUrl: 'https://www.youtube.com/watch?v=V3n-pR8zX1c', lifecycleStatus: 'SUPERSEDED', removalReason: null, supersededByPublicationId: 1002, revenueOption: 'CUSTOM', appliedRate: '2.80', publishedAt: '2026-10-01T18:00:00+09:00', createdAt: '2026-10-01T18:00:00+09:00', version: 0, performance: { viewCount: 100000, likeCount: 6700, commentCount: 350, syncStatus: 'SUCCESS', lastAttemptedAt: '2026-10-12T13:00:00+09:00', lastSuccessAt: '2026-10-12T13:00:00+09:00', lastErrorMessage: null }, statusHistory: [{ fromStatus: null, toStatus: 'CURRENT', fromRemovalReason: null, toRemovalReason: null, relatedPublicationId: null, changedByName: '테스트 사용자', changedAt: '2026-10-01T18:00:00+09:00', reason: '최초 게시' }, { fromStatus: 'CURRENT', toStatus: 'SUPERSEDED', fromRemovalReason: null, toRemovalReason: null, relatedPublicationId: 1002, changedByName: '테스트 사용자', changedAt: '2026-10-13T18:00:00+09:00', reason: '수정본으로 교체' }] },
                { publicationId: 1002, channelId: 1, channelName: 'YMS 메인 채널', youtubeVideoId: 'qM5tY_2wK9B', youtubeVideoUrl: 'https://www.youtube.com/watch?v=qM5tY_2wK9B', lifecycleStatus: 'CURRENT', removalReason: null, supersededByPublicationId: null, revenueOption: 'DEFAULT', appliedRate: '3.00', publishedAt: '2026-10-13T18:00:00+09:00', createdAt: '2026-10-13T18:00:00+09:00', version: 0, performance: { viewCount: 50000, likeCount: 3200, commentCount: 180, syncStatus: 'SUCCESS', lastAttemptedAt: '2026-10-19T13:00:00+09:00', lastSuccessAt: '2026-10-19T13:00:00+09:00', lastErrorMessage: null }, statusHistory: [{ fromStatus: null, toStatus: 'CURRENT', fromRemovalReason: null, toRemovalReason: null, relatedPublicationId: 1001, changedByName: '테스트 사용자', changedAt: '2026-10-13T18:00:00+09:00', reason: '수정본 게시' }] }
            ]
        }]
    },
    {
        projectId: 12, workspaceId: 1, title: '카메라 Shorts #1', content: '핵심 기능 30초 요약', channelId: 2, channelName: 'YMS Shorts', projectGroupId: 1, projectGroupName: '신제품 카메라 협찬', videoType: 'SHORTS', status: 'UPLOADED', ownerWorkspaceMemberId: 102, ownerName: '윤공동', dueDate: '2026-10-03', plannedUploadDate: '2026-10-05', archivedAt: '2026-10-12T09:00:00+09:00', updatedAt: '2026-10-12T09:00:00+09:00', taskCount: 3, completedTaskCount: 3, isParticipant: false, workerAmount: '350000.00', directExpenseAmount: '0.00', directRevenueAmount: '0.00', members: [{ workspaceMemberId: 102, userId: 24602, name: '윤공동', permission: 'EDIT', active: true, isOwner: true }, { workspaceMemberId: 104, userId: 24604, name: '이편집', permission: 'EDIT', active: true, isOwner: false }], statusHistory: [{ status: 'UPLOADED', changedAt: '2026-10-05T18:00:00+09:00', changedByName: '윤공동' }], videoContents: []
    },
    {
        projectId: 13, workspaceId: 1, title: '가을 굿즈 티저', content: null, channelId: 2, channelName: 'YMS Shorts', projectGroupId: 2, projectGroupName: '가을 굿즈 소개', videoType: 'SHORTS', status: 'PLANNING', ownerWorkspaceMemberId: 102, ownerName: '윤공동', dueDate: null, plannedUploadDate: null, archivedAt: null, updatedAt: '2026-10-18T08:00:00+09:00', taskCount: 21, completedTaskCount: 0, isParticipant: false, workerAmount: '0.00', directExpenseAmount: '0.00', directRevenueAmount: '0.00', members: [{ workspaceMemberId: 102, userId: 24602, name: '윤공동', permission: 'EDIT', active: true, isOwner: true }], statusHistory: [{ status: 'PLANNING', changedAt: '2026-10-18T08:00:00+09:00', changedByName: '윤공동' }], videoContents: []
    },
    {
        projectId: 14, workspaceId: 1, title: '10월 편집 비하인드', content: '편집자의 작업 과정을 소개합니다.', channelId: 1, channelName: 'YMS 메인 채널', projectGroupId: null, projectGroupName: null, videoType: 'LONG', status: 'EDITING', ownerWorkspaceMemberId: 104, ownerName: '이편집', dueDate: '2026-10-28', plannedUploadDate: '2026-10-31', archivedAt: null, updatedAt: '2026-10-20T09:00:00+09:00', taskCount: 2, completedTaskCount: 1, isParticipant: true, workerAmount: '600000.00', directExpenseAmount: '0.00', directRevenueAmount: '0.00', members: [{ workspaceMemberId: 104, userId: 24604, name: '이편집', permission: 'EDIT', active: true, isOwner: true }, { workspaceMemberId: 101, userId: 24601, name: '테스트 사용자', permission: 'VIEW', active: true, isOwner: false }], statusHistory: [{ status: 'EDITING', changedAt: '2026-10-20T09:00:00+09:00', changedByName: '이편집' }], videoContents: []
    },
    {
        projectId: 15, workspaceId: 1, title: '장비 세팅 Shorts', content: null, channelId: 3, channelName: '테크 리뷰', projectGroupId: null, projectGroupName: null, videoType: 'SHORTS', status: 'PLANNING', ownerWorkspaceMemberId: 101, ownerName: '테스트 사용자', dueDate: null, plannedUploadDate: null, archivedAt: null, updatedAt: '2026-10-17T11:00:00+09:00', taskCount: 1, completedTaskCount: 0, isParticipant: true, workerAmount: '200000.00', directExpenseAmount: '0.00', directRevenueAmount: '0.00', members: [{ workspaceMemberId: 101, userId: 24601, name: '테스트 사용자', permission: 'EDIT', active: true, isOwner: true }], statusHistory: [{ status: 'PLANNING', changedAt: '2026-10-17T11:00:00+09:00', changedByName: '테스트 사용자' }], videoContents: []
    },
    {
        // 일반 멤버가 소유권 없이 참여한 프로젝트의 조회·권한 경계를 확인하는 가벼운 Mock입니다.
        projectId: 31, workspaceId: 2, title: '샘플 채널 콘텐츠', content: 'Sample Creator Team의 일반 멤버 참여 화면을 확인합니다.',
        channelId: 21, channelName: 'Sample Creator', projectGroupId: null, projectGroupName: null, videoType: 'LONG', status: 'EDITING',
        ownerWorkspaceMemberId: 201, ownerName: '샘플 크리에이터', dueDate: '2026-09-18', plannedUploadDate: '2026-09-20',
        archivedAt: null, updatedAt: '2026-09-14T09:00:00+09:00', taskCount: 1, completedTaskCount: 0, isParticipant: true,
        workerAmount: '250000.00', directExpenseAmount: '0.00', directRevenueAmount: '0.00',
        members: [{ workspaceMemberId: 201, userId: 24621, name: '샘플 크리에이터', permission: 'EDIT', active: true, isOwner: true }, { workspaceMemberId: 202, userId: 24601, name: '테스트 사용자', permission: 'VIEW', active: true, isOwner: false }],
        statusHistory: [{ status: 'PLANNING', changedAt: '2026-09-01T09:00:00+09:00', changedByName: '샘플 크리에이터' }, { status: 'EDITING', changedAt: '2026-09-14T09:00:00+09:00', changedByName: '샘플 크리에이터' }], videoContents: []
    },
    {
        // 일반 멤버가 소유권 없이 편집에 참여한 프로젝트의 수정 권한 경계를 확인합니다.
        projectId: 32, workspaceId: 2, title: '두 번째 제작팀 마감 작업', content: '편집 참여자는 제작 정보만 수정할 수 있는지 확인합니다.',
        channelId: 21, channelName: 'Sample Creator', projectGroupId: null, projectGroupName: null, videoType: 'SHORTS', status: 'EDITING',
        ownerWorkspaceMemberId: 201, ownerName: '샘플 크리에이터', dueDate: '2026-09-29', plannedUploadDate: '2026-09-30',
        archivedAt: null, updatedAt: '2026-09-26T09:00:00+09:00', taskCount: 1, completedTaskCount: 0, isParticipant: true,
        workerAmount: '180000.00', directExpenseAmount: '0.00', directRevenueAmount: '0.00',
        members: [{ workspaceMemberId: 201, userId: 24621, name: '샘플 크리에이터', permission: 'EDIT', active: true, isOwner: true }, { workspaceMemberId: 202, userId: 24601, name: '테스트 사용자', permission: 'EDIT', active: true, isOwner: false }],
        statusHistory: [{ status: 'PLANNING', changedAt: '2026-09-10T09:00:00+09:00', changedByName: '샘플 크리에이터' }, { status: 'EDITING', changedAt: '2026-09-26T09:00:00+09:00', changedByName: '샘플 크리에이터' }], videoContents: []
    }
];

// 합본 결과물의 N:M 조회와 대표 Project 삭제 이전을 검증하도록 Project #12에도 같은 결과물을 연결합니다.
const sharedCameraContent = projects.find(project => project.projectId === 11)?.videoContents[0];
if (sharedCameraContent) {
    sharedCameraContent.connectedProjectIds = [11, 12];
    projects = projects.map(project => project.projectId === 12
        ? { ...project, videoContents: [sharedCameraContent] }
        : project);
}

export type StoredProjectMemberMeta = {
    projectMemberId: number;
    projectId: number;
    workspaceMemberId: number;
    joinedAt: string;
    leftAt: string | null;
    incompleteTaskCount: number;
};

export type StoredProjectMemberHistory = {
    historyId: number;
    projectMemberId: number;
    eventType: ProjectMemberAuditEvent;
    fromPermission: ProjectMemberPermission | null;
    toPermission: ProjectMemberPermission | null;
    fromActive: boolean | null;
    toActive: boolean;
    changeSource: 'SYSTEM' | 'PROJECT_MEMBER_MANAGEMENT' | 'WORKSPACE_MEMBERSHIP';
    changedByWorkspaceMemberId: number | null;
    changedByName: string;
    changedAt: string;
};

export type StoredProjectOwnerHistory = {
    historyId: number;
    projectId: number;
    fromProjectMemberId: number;
    toProjectMemberId: number;
    changedByWorkspaceMemberId: number;
    changedByName: string;
    changedAt: string;
};

const projectMemberMeta = new Map<number, StoredProjectMemberMeta>();
type ProjectChangeSource = 'local' | 'remote';
type ProjectChangeListener = (before: ProjectDetail | null, after: ProjectDetail | null, source: ProjectChangeSource) => void;
const projectChangeListeners = new Set<ProjectChangeListener>();

/** 같은 탭의 Mock 기능에 저장 완료된 프로젝트 상태를 전달합니다. */
export function subscribeProjectChanges(listener: ProjectChangeListener): () => void {
    projectChangeListeners.add(listener);
    return () => { projectChangeListeners.delete(listener); };
}

/** 채팅 참여 초기화가 다음 Mock 요청 전에 끝나도록 동기적으로 알립니다. */
function notifyProjectChange(before: ProjectDetail | null, after: ProjectDetail | null, source: ProjectChangeSource = 'local') {
    for (const listener of projectChangeListeners) listener(before, after, source);
}
let projectMemberHistories: StoredProjectMemberHistory[] = [];
let projectOwnerHistories: StoredProjectOwnerHistory[] = [];
let nextMemberHistoryId = 1;
let nextOwnerHistoryId = 1;

/** Project와 Workspace Member 조합으로 Mock에서 재사용할 안정적인 Project Member ID를 만듭니다. */
export function getProjectMemberId(projectId: number, workspaceMemberId: number): number {
    return projectId * 100_000 + workspaceMemberId;
}

/** 감사 기능 도입 전에 존재한 Project 데이터에 SYSTEM BASELINE을 한 번만 준비합니다. */
function initializeExistingProjectMemberRecords(project: ProjectDetail) {
    const baselineAt = project.statusHistory[0]?.changedAt ?? project.updatedAt;
    const incompleteTaskCount = Math.max(0, project.taskCount - project.completedTaskCount);
    const primaryAssignee = project.members.find(member => !member.isOwner && member.permission === 'EDIT')
        ?? project.members.find(member => member.permission === 'EDIT');

    project.members.forEach(member => {
        const projectMemberId = getProjectMemberId(project.projectId, member.workspaceMemberId);
        if (projectMemberMeta.has(projectMemberId)) return;

        // 담당 Task 저장소가 없는 현재 Mock에서는 미완료 작업을 대표 EDIT 참여자에게 배정해 영향 수를 검증합니다.
        projectMemberMeta.set(projectMemberId, {
            projectMemberId,
            projectId: project.projectId,
            workspaceMemberId: member.workspaceMemberId,
            joinedAt: baselineAt,
            leftAt: member.active ? null : project.updatedAt,
            incompleteTaskCount: primaryAssignee?.workspaceMemberId === member.workspaceMemberId
                ? incompleteTaskCount
                : 0
        });
        projectMemberHistories.push({
            historyId: nextMemberHistoryId++,
            projectMemberId,
            eventType: 'BASELINE',
            fromPermission: null,
            toPermission: member.permission,
            fromActive: null,
            toActive: member.active,
            changeSource: 'SYSTEM',
            changedByWorkspaceMemberId: null,
            changedByName: 'SYSTEM',
            changedAt: baselineAt
        });
    });
}

projects.forEach(initializeExistingProjectMemberRecords);

/** 새 Project의 최초 참여자를 실제 생성 시점의 JOINED 감사 사건으로 기록합니다. */
function initializeCreatedProjectMemberRecords(project: ProjectDetail) {
    const joinedAt = project.statusHistory[0]?.changedAt ?? project.updatedAt;
    const changedByName = project.statusHistory[0]?.changedByName ?? project.ownerName;

    project.members.forEach(member => {
        const projectMemberId = getProjectMemberId(project.projectId, member.workspaceMemberId);
        projectMemberMeta.set(projectMemberId, {
            projectMemberId,
            projectId: project.projectId,
            workspaceMemberId: member.workspaceMemberId,
            joinedAt,
            leftAt: member.active ? null : joinedAt,
            incompleteTaskCount: 0
        });
        projectMemberHistories.push({
            historyId: nextMemberHistoryId++,
            projectMemberId,
            eventType: 'JOINED',
            fromPermission: null,
            toPermission: member.permission,
            fromActive: null,
            toActive: member.active,
            changeSource: 'SYSTEM',
            changedByWorkspaceMemberId: project.ownerWorkspaceMemberId,
            changedByName,
            changedAt: joinedAt
        });
    });
}

/** Project Member의 현재 참여 기간과 Mock 담당 작업 수를 복사해 반환합니다. */
export function readProjectMemberMeta(projectId: number, workspaceMemberId: number): StoredProjectMemberMeta | null {
    const meta = projectMemberMeta.get(getProjectMemberId(projectId, workspaceMemberId));
    return meta ? { ...meta } : null;
}

/** 새 참여 또는 재참여의 현재 메타를 저장하고 같은 Project Member ID를 계속 사용합니다. */
export function saveProjectMemberMeta(meta: StoredProjectMemberMeta) {
    projectMemberMeta.set(meta.projectMemberId, { ...meta });
}

/** 참여·권한 변경 사건을 append-only 감사 이력에 기록합니다. */
export function appendProjectMemberHistory(history: Omit<StoredProjectMemberHistory, 'historyId'>) {
    projectMemberHistories = [...projectMemberHistories, {
        ...history,
        historyId: nextMemberHistoryId++
    }];
}

/** 관리 화면의 멤버별 이력 모달에서 사용할 참여·권한 감사 이력을 반환합니다. */
export function readProjectMemberHistories(projectMemberId: number): StoredProjectMemberHistory[] {
    return projectMemberHistories
        .filter(history => history.projectMemberId === projectMemberId)
        .map(history => ({ ...history }));
}

/** 소유권 이전 사건을 참여 권한 이력과 분리해 append-only로 기록합니다. */
export function appendProjectOwnerHistory(history: Omit<StoredProjectOwnerHistory, 'historyId'>) {
    projectOwnerHistories = [...projectOwnerHistories, {
        ...history,
        historyId: nextOwnerHistoryId++
    }];
}

/** 선택한 멤버가 이전·신규 Owner였던 소유권 변경 이력을 반환합니다. */
export function readProjectOwnerHistories(projectId: number, projectMemberId: number): StoredProjectOwnerHistory[] {
    return projectOwnerHistories
        .filter(history => history.projectId === projectId && (
            history.fromProjectMemberId === projectMemberId
            || history.toProjectMemberId === projectMemberId
        ))
        .map(history => ({ ...history }));
}

// 새 프로젝트의 숫자 ID는 탭별로 다를 수 있으므로 생성 시 발급한 식별자로 연결합니다.
const creationIds = new Map<number, string>();
const videoCreationIds = new Map<number, string>();
// 잠금이 없는 탭에서 제목 수정과 연결 해제가 같은 버전으로 확정돼도 관계 변경을 잃지 않습니다.
const videoLinkVersions = new Map<string, number>();
const privatePrimaryLocks = new Map<number, { name: string; release: () => void }>();

/** 번호가 같은 신규 프로젝트도 생성 식별자가 다르면 별개로 판정합니다. */
function primaryLockPrefix(workspaceId: number, projectId: number) {
    return `yms-mock-video-primary/${workspaceId}/${creationIds.get(projectId) ?? projectId}/`;
}

/** 삭제 화면과 저장·동기화에서 모두 보관되지 않은 다른 연결 프로젝트만 새 대표 후보로 사용합니다. */
export function activePrimaryProjectIds(workspaceId: number, projectId: number, connectedIds: readonly number[]) {
    return connectedIds.filter(id => id !== projectId && projects.some(project =>
        project.workspaceId === workspaceId && project.projectId === id && project.archivedAt === null));
}

/** 다른 탭에 원본이 없는 영상은 제목·게시물 대신 삭제 시 대표 지정이 필요하다는 사실만 공유합니다. */
function trackPrivatePrimary(content: ProjectDetail['videoContents'][number]) {
    const creation = videoCreationIds.get(content.videoContentId);
    if (!creation || typeof window === 'undefined' || !window.navigator?.locks?.query) return;
    const primary = projects.find(project => project.projectId === content.primaryProjectId);
    const name = primary && activePrimaryProjectIds(primary.workspaceId, primary.projectId, content.connectedProjectIds).length
        ? primaryLockPrefix(primary.workspaceId, primary.projectId) + creation : null;
    const previous = privatePrimaryLocks.get(content.videoContentId);
    if (previous?.name === name) return;
    previous?.release();
    privatePrimaryLocks.delete(content.videoContentId);
    if (name) privatePrimaryLocks.set(content.videoContentId, { name, release: holdMockTabLock(window.navigator.locks, name) });
}

/** 요청 탭에서 대표를 지정할 수 없는 영상이 있으면 어느 탭에서도 삭제를 확정하지 않습니다. */
export async function hasOtherTabPrimary(workspaceId: number, projectId: number) {
    if (typeof window === 'undefined' || !window.navigator?.locks?.query) return false;
    const prefix = primaryLockPrefix(workspaceId, projectId);
    const local = new Set(Array.from(privatePrimaryLocks.values(), entry => entry.name));
    const { held } = await window.navigator.locks.query();
    return held?.some(({ name }) => name?.startsWith(prefix) && !local.has(name)) ?? false;
}

/** 같은 숫자 번호를 발급한 다른 탭의 비공개 영상과 구분합니다. 공통 초기 영상은 기존 번호를 사용합니다. */
export function registerVideoCreation(videoContentId: number) {
    videoCreationIds.set(videoContentId, crypto.getRandomValues(new Uint32Array(4)).join('-'));
}

export type MockProjectCreation = Pick<ProjectDetail,
    'title' | 'content' | 'channelId' | 'channelName' | 'projectGroupId' | 'projectGroupName'
    | 'videoType' | 'status' | 'dueDate' | 'plannedUploadDate'
> & { creationId: string; createdAt: string };

/** 브라우저에서 받은 기본 정보는 프로젝트 목록·참여자 화면이 사용할 수 있는 형식으로만 허용합니다. */
export function validProjectSnapshot(project: MockProjectCreation) {
    return project && typeof project.creationId === 'string' && project.creationId.length > 0
        && typeof project.createdAt === 'string' && Number.isFinite(Date.parse(project.createdAt))
        && typeof project.title === 'string' && project.title.trim().length > 0 && project.title.length <= 150
        && Number.isSafeInteger(project.channelId) && project.channelId > 0 && typeof project.channelName === 'string'
        && (project.projectGroupId === null || (Number.isSafeInteger(project.projectGroupId) && project.projectGroupId > 0))
        && [project.content, project.projectGroupName, project.dueDate, project.plannedUploadDate]
            .every(value => value === null || typeof value === 'string')
        && ['LONG', 'SHORTS'].includes(project.videoType)
        && ['PLANNING', 'EDITING', 'REVIEW', 'UPLOADED', 'CANCELLED'].includes(project.status);
}

/** 생성 이후 열린 탭에서 소유권 이전이 첫 알림이면 프로젝트 기본 정보도 함께 복원합니다. */
export function readProjectCreation(project: ProjectDetail): MockProjectCreation | undefined {
    const creationId = creationIds.get(project.projectId);
    if (!creationId) return undefined;
    const { title, content, channelId, channelName, projectGroupId, projectGroupName, videoType, status, dueDate, plannedUploadDate } = project;
    return {
        creationId, createdAt: project.statusHistory[0]?.changedAt ?? project.updatedAt,
        title, content, channelId, channelName, projectGroupId, projectGroupName, videoType, status, dueDate, plannedUploadDate
    };
}

export type ProjectIdentity = {
    projectId: number;
    createdAt: string;
    creationId?: string;
};

/** 초기 데이터는 공통 번호와 생성 시각으로, 추가된 프로젝트는 생성 식별자로 구분합니다. */
export function projectIdentity(project: ProjectDetail): ProjectIdentity {
    return {
        projectId: project.projectId, createdAt: project.statusHistory[0]?.changedAt ?? project.updatedAt,
        creationId: creationIds.get(project.projectId)
    };
}

/** 다른 탭의 번호를 그대로 사용하지 않고 같은 제작팀의 같은 프로젝트인지 확인합니다. */
export function findSyncedProject(workspaceId: number, ref: ProjectIdentity) {
    const project = projects.find(item => item.workspaceId === workspaceId
        && (ref.creationId ? creationIds.get(item.projectId) === ref.creationId
            : !creationIds.has(item.projectId) && item.projectId === ref.projectId));
    return project && projectIdentity(project).createdAt === ref.createdAt ? project : null;
}

/** 영상에 실제로 연결된 기존 대표만 확인합니다. 삭제된 대표는 이력용으로만 사용합니다. */
export function readVideoPrimary(
    workspaceId: number, content: ProjectDetail['videoContents'][number], expected?: ProjectIdentity
) {
    const id = content.primaryProjectId;
    if (!content.connectedProjectIds.includes(id)) return null;
    const current = projects.find(item => item.workspaceId === workspaceId && item.projectId === id);
    const historical = !current && deletedProjectFinance.find(item => item.workspaceId === workspaceId
        && item.projectId === id && item.videoContents.some(video =>
            video.videoContentId === content.videoContentId && video.primaryProjectId === id));
    const source = current ? { project: current, identity: projectIdentity(current), deleted: false as const }
        : historical ? { project: historical, identity: historical.identity, deleted: true as const } : null;
    if (!source) return null;
    const { identity } = source;
    if (expected && (expected.createdAt !== identity.createdAt || expected.creationId !== identity.creationId
        || (!identity.creationId && expected.projectId !== identity.projectId))) return null;
    return source;
}

export type MockParticipationChange = {
    project: ProjectIdentity;
    action: 'ADD' | 'PERMISSION' | 'REMOVE';
    participants: Pick<WorkspaceMember, 'workspaceMemberId' | 'userId' | 'joinedAt'>[];
    permission: ProjectMemberPermission;
    changedAt: string;
};

/** 송수신 탭 모두 같은 참여 기간과 감사 이력을 기록하되 작업 배정 수는 각 저장소에서 유지합니다. */
export function applyProjectParticipation(
    project: ProjectDetail, change: MockParticipationChange,
    participants: Pick<WorkspaceMember, 'workspaceMemberId' | 'userId' | 'name'>[],
    actor: Pick<WorkspaceMember, 'workspaceMemberId' | 'name'>, source: ProjectChangeSource
) {
    const { action, permission, changedAt } = change;
    const { projectId } = project;
    const members = [...project.members];
    for (const { workspaceMemberId, userId, name } of participants) {
        const index = members.findIndex(item => item.workspaceMemberId === workspaceMemberId);
        const previous = members[index];
        const active = action !== 'REMOVE';
        const next = { workspaceMemberId, userId, name, permission, active, isOwner: false };
        if (previous) members[index] = next;
        else members.push(next);

        const projectMemberId = getProjectMemberId(projectId, workspaceMemberId);
        const meta = projectMemberMeta.get(projectMemberId);
        saveProjectMemberMeta({
            projectMemberId, projectId, workspaceMemberId, incompleteTaskCount: meta?.incompleteTaskCount ?? 0,
            joinedAt: action === 'ADD' ? changedAt : meta?.joinedAt ?? changedAt, leftAt: active ? null : changedAt
        });
        appendProjectMemberHistory({
            projectMemberId, eventType: action === 'REMOVE' ? 'LEFT' : action === 'PERMISSION' ? 'PERMISSION_CHANGED'
                : previous ? 'REJOINED' : 'JOINED',
            fromPermission: previous?.permission ?? null, toPermission: permission,
            fromActive: previous?.active ?? null, toActive: active, changeSource: 'PROJECT_MEMBER_MANAGEMENT',
            changedByWorkspaceMemberId: actor.workspaceMemberId, changedByName: actor.name, changedAt
        });
    }
    const updated = { ...project, members, updatedAt: changedAt };
    replaceProject(updated, source);
    return updated;
}

export type MockProjectState = ProjectIdentity & Pick<ProjectDetail, 'status' | 'statusHistory' | 'archivedAt' | 'updatedAt'> & {
    stateChangedAt: string;
};

// 소유권 이전 시각과 보관·복원 시각은 다릅니다. 복원 시에는 archivedAt이 사라지므로 별도로 보존합니다.
const stateChangedTimes = new Map<number, string>();
// 영상·보관 변경과 별개로 마지막 그룹 배정만 비교합니다.
const groupChangedTimes = new Map<number, string>();

/** 재가입 탭은 이전 관리 권한을 복원하지 않고 변경된 프로젝트의 최종 그룹만 적용합니다. */
export function readGroupAssignments(workspaceId: number) {
    return projects.flatMap(project => {
        const changedAt = groupChangedTimes.get(project.projectId);
        return project.workspaceId === workspaceId && changedAt
            ? [{ action: 'ASSIGN' as const, changedAt, projectGroupId: project.projectGroupId, projects: [projectIdentity(project)] }]
            : [];
    });
}

/** 제목이나 소유자 변경이 보관 이력보다 최신인 것처럼 처리되지 않도록 상태 변경만 비교합니다. */
function lastStateChange(project: ProjectDetail) {
    return stateChangedTimes.get(project.projectId) ?? project.archivedAt ?? project.statusHistory.at(-1)?.changedAt ?? project.updatedAt;
}

/** 보관 변경과 소유권 이전에 같은 상태 이력을 전달해 늦게 열린 탭도 변경 가능 여부를 판정합니다. */
export function projectStateChange(project: ProjectDetail, stateChangedAt = project.updatedAt): MockProjectState {
    const { status, statusHistory, archivedAt, updatedAt } = project;
    return { ...projectIdentity(project), status, statusHistory, archivedAt, updatedAt, stateChangedAt };
}

/** 상태와 보관 여부가 서로 모순되거나 손상된 이벤트를 반영하지 않습니다. */
export function validProjectState(state: MockProjectState): boolean {
    return !!state && isTransferTime(state.updatedAt) && isTransferTime(state.stateChangedAt) && Array.isArray(state.statusHistory)
        && state.statusHistory[0]?.changedAt === state.createdAt
        && state.statusHistory.at(-1)?.status === state.status
        && state.statusHistory.every(item => isTransferTime(item?.changedAt) && typeof item.changedByName === 'string'
            && ['PLANNING', 'EDITING', 'REVIEW', 'UPLOADED', 'CANCELLED'].includes(item.status))
        && (state.archivedAt === null || (isTransferTime(state.archivedAt) && ['UPLOADED', 'CANCELLED'].includes(state.status)));
}

/** 다른 탭의 상태 변경은 이 탭의 금액·참여·콘텐츠를 유지한 채 적용합니다. */
export function syncProjectState(workspaceId: number, state: MockProjectState, actor: Pick<WorkspaceMember, 'workspaceMemberId' | 'workspaceRole'>) {
    if (!validProjectState(state)) return;
    const project = findSyncedProject(workspaceId, state);
    if (!project) return;
    if (actor.workspaceRole === 'MEMBER' && actor.workspaceMemberId !== project.ownerWorkspaceMemberId) {
        const editor = project.members.some(member => member.workspaceMemberId === actor.workspaceMemberId
            && member.active && member.permission === 'EDIT');
        // 편집자가 제작 단계로 복귀시키면 직접 보관 해제 권한 없이도 자동 복원됩니다.
        const restored = state.archivedAt === null && ['PLANNING', 'EDITING', 'REVIEW'].includes(state.status);
        if (!editor || (!restored && state.archivedAt !== project.archivedAt)) return;
    }
    applyLatestState(project, state);
}

/** 실시간 알림과 이탈 시점의 복구 정보가 겹치면 마지막 상태 변경만 채택합니다. */
function applyLatestState(project: ProjectDetail, state: MockProjectState) {
    if (Date.parse(state.stateChangedAt) <= Date.parse(lastStateChange(project))) return;
    const { status, statusHistory, archivedAt, updatedAt } = state;
    stateChangedTimes.set(project.projectId, state.stateChangedAt);
    replaceProject({ ...project, status, statusHistory, archivedAt, updatedAt }, 'remote');
}

export type MockOwnerTransfer = MockProjectState & {
    kind: 'TRANSFERRED';
    ownerUserId: number;
    joinedAt: string;
    transfers: Pick<StoredProjectOwnerHistory, 'fromProjectMemberId' | 'toProjectMemberId' | 'changedByWorkspaceMemberId' | 'changedAt'>[];
    participation: Pick<StoredProjectMemberHistory, 'eventType' | 'fromPermission' | 'toPermission' | 'changeSource' | 'changedByWorkspaceMemberId' | 'changedAt'>[];
};

export type MockOwnedProjectDeletion = ProjectIdentity & {
    kind: 'DELETED';
    formerWorkspaceMemberId: number;
    ownerAtDeletion: number;
    transfers: MockOwnerTransfer['transfers'];
    primaryReassignments: {
        videoContentId: number;
        videoCreationId?: string;
        replacement: MockProjectState;
        creation?: MockProjectCreation;
        ownerWorkspaceMemberId: number;
        ownerUserId: number;
        version: number;
        history: PrimaryProjectHistory;
    }[];
};

export type MockDepartureProjectChange = MockOwnerTransfer | MockOwnedProjectDeletion
    | (MockProjectState & { kind: 'REPLACEMENT_STATE' });

// 이탈 알림에 필요한 삭제 당시 소유자와 대표 변경은 재무 응답과 분리합니다.
const deletedOwnerships: { workspaceId: number; userId: number; change: MockOwnedProjectDeletion }[] = [];

/** 소유권 이전과 이탈 알림에서 같은 보관 상태, 참여 기간 및 소유권 변경 순서를 전달합니다. */
export function projectOwnerTransferChange(
    project: ProjectDetail, pending?: Omit<StoredProjectOwnerHistory, 'historyId'>
): MockOwnerTransfer | null {
    const owner = project.members.find(member => member.workspaceMemberId === project.ownerWorkspaceMemberId);
    const meta = readProjectMemberMeta(project.projectId, project.ownerWorkspaceMemberId);
    if (!owner?.active || !owner.isOwner || owner.permission !== 'EDIT' || !meta || meta.leftAt) return null;

    // 이전 알림을 놓친 탭도 이력의 연속성을 검증할 수 있도록 이번 요청까지 순서대로 전달합니다.
    const history: Omit<StoredProjectOwnerHistory, 'historyId'>[] = projectOwnerHistories.filter(item => item.projectId === project.projectId);
    if (pending) history.push(pending);
    const transfers = history.map(({ fromProjectMemberId, toProjectMemberId, changedByWorkspaceMemberId, changedAt }) =>
        ({ fromProjectMemberId, toProjectMemberId, changedByWorkspaceMemberId, changedAt }));
    // 별도 권한 변경 없이 처음부터 EDIT였던 참여자의 초기 이력도 포함합니다.
    const participation = readProjectMemberHistories(meta.projectMemberId)
        .filter(item => item.toActive && Date.parse(item.changedAt) >= Date.parse(meta.joinedAt))
        .map(({ eventType, fromPermission, toPermission, changeSource, changedByWorkspaceMemberId, changedAt }) =>
            ({ eventType, fromPermission, toPermission, changeSource, changedByWorkspaceMemberId, changedAt }));
    return {
        kind: 'TRANSFERRED', ...projectStateChange(project, lastStateChange(project)),
        ownerUserId: owner.userId, joinedAt: meta.joinedAt, transfers, participation
    };
}

/** 이탈자의 삭제·이전 기록과 삭제로 지정한 새 대표의 이탈 시점 상태만 전파합니다. */
export function readDepartureProjectChanges(workspaceId: number, userId: number): MockDepartureProjectChange[] {
    const changes: MockDepartureProjectChange[] = [];
    const replacements = new Map<number | string, MockProjectState>();
    const included = new Set<number | string>();
    // 삭제 순서대로 따라가야 이후 다른 소유자가 새 대표까지 삭제한 경우에도 그 프로젝트를 복구하지 않습니다.
    for (const item of deletedOwnerships) {
        const { change } = item;
        const key = change.creationId ?? change.projectId;
        if (item.workspaceId !== workspaceId || included.has(key)) continue;
        if (item.userId !== userId && (!replacements.has(key) || change.formerWorkspaceMemberId !== change.ownerAtDeletion)) continue;
        included.add(key);
        changes.push(change);
        for (const { replacement } of change.primaryReassignments) {
            replacements.set(replacement.creationId ?? replacement.projectId, replacement);
        }
    }
    for (const ref of replacements.values()) {
        const current = findSyncedProject(workspaceId, ref);
        if (!current || Date.parse(lastStateChange(current)) <= Date.parse(ref.stateChangedAt)) continue;
        changes.push({ kind: 'REPLACEMENT_STATE', ...projectStateChange(current, lastStateChange(current)) });
    }
    for (const project of projects) {
        if (project.workspaceId !== workspaceId) continue;
        const former = project.members.find(member => member.userId === userId);
        if (!former || former.isOwner) continue;

        const formerId = getProjectMemberId(project.projectId, former.workspaceMemberId);
        if (!hasTransferredProject(project.projectId, formerId)) continue;
        const change = projectOwnerTransferChange(project);
        if (change) changes.push(change);
    }
    return changes;
}

/** 소유권 이전과 별도로 처리된 참여·권한 변경을 원래 처리자와 시각으로 한 번만 기록합니다. */
function syncOwnerParticipation(change: MockOwnerTransfer, owner: WorkspaceMember, members: WorkspaceMember[]): boolean {
    const projectMemberId = getProjectMemberId(change.projectId, owner.workspaceMemberId);
    const meta = projectMemberMeta.get(projectMemberId);
    const existing = readProjectMemberHistories(projectMemberId);
    const pending: Omit<StoredProjectMemberHistory, 'historyId'>[] = [];
    if (change.participation.at(-1)?.toPermission !== 'EDIT') return false;
    for (const item of change.participation) {
        if (!item || !isTransferTime(item.changedAt)) return false;
        // 늦게 열린 탭의 BASELINE은 같은 참여 기간에 이미 기록한 실제 가입 사건보다 우선하지 않습니다.
        if (item.eventType === 'BASELINE') {
            if (item.changeSource !== 'SYSTEM' || item.changedByWorkspaceMemberId !== null
                || item.fromPermission !== null || item.changedAt !== change.joinedAt) return false;
            if (existing.some(entry => entry.changedAt === item.changedAt && entry.toActive
                && ['JOINED', 'REJOINED', 'BASELINE'].includes(entry.eventType))) continue;
        }
        const recorded = existing.some(entry => entry.changedAt === item.changedAt && entry.eventType === item.eventType
            && entry.toActive && entry.toPermission === item.toPermission);
        if (recorded) continue;
        const actor = members.find(member => member.workspaceMemberId === item.changedByWorkspaceMemberId);
        const system = item.changeSource === 'SYSTEM';
        if ((!system && (item.changeSource !== 'PROJECT_MEMBER_MANAGEMENT' || !actor))
            || !['BASELINE', 'JOINED', 'REJOINED', 'PERMISSION_CHANGED'].includes(item.eventType)
            || (item.fromPermission !== null && !['EDIT', 'VIEW'].includes(item.fromPermission))
            || (item.toPermission !== 'EDIT' && item.toPermission !== 'VIEW')) return false;
        pending.push({
            projectMemberId, eventType: item.eventType, fromPermission: item.fromPermission, toPermission: item.toPermission,
            fromActive: item.eventType === 'JOINED' || item.eventType === 'BASELINE' ? null : item.eventType === 'PERMISSION_CHANGED',
            toActive: true, changeSource: item.changeSource, changedByWorkspaceMemberId: actor?.workspaceMemberId ?? null,
            changedByName: actor?.name ?? 'SYSTEM', changedAt: item.changedAt
        });
    }
    // 이전 확정과 탈퇴 사이 수신 탭에서 변경한 권한도 보존하고 동기화 시점에 복구 이력을 남깁니다.
    const latest = [...existing, ...pending].sort((a, b) => Date.parse(b.changedAt) - Date.parse(a.changedAt))[0];
    if (!latest) return false;
    if (!latest.toActive || latest.toPermission !== 'EDIT') {
        pending.push({
            projectMemberId, eventType: latest.toActive ? 'PERMISSION_CHANGED' : 'REJOINED',
            fromPermission: latest.toPermission, toPermission: 'EDIT', fromActive: latest.toActive, toActive: true,
            changeSource: 'SYSTEM', changedByWorkspaceMemberId: null, changedByName: 'SYSTEM', changedAt: new Date().toISOString()
        });
    }
    saveProjectMemberMeta({
        projectMemberId, projectId: change.projectId, workspaceMemberId: owner.workspaceMemberId,
        joinedAt: change.joinedAt, leftAt: null, incompleteTaskCount: meta?.incompleteTaskCount ?? 0
    });
    pending.forEach(appendProjectMemberHistory);
    return true;
}

/** 손상된 브라우저 이벤트의 시각을 감사 이력에 기록하지 않습니다. */
function isTransferTime(value: unknown): value is string {
    return typeof value === 'string' && Number.isFinite(Date.parse(value));
}

/** 이탈자가 해당 프로젝트의 소유권을 실제로 넘긴 이력이 있는지 검사합니다. */
function hasTransferredProject(projectId: number, formerProjectMemberId: number) {
    return projectOwnerHistories.some(item => item.projectId === projectId && item.fromProjectMemberId === formerProjectMemberId);
}

/** 이탈자가 소유했던 프로젝트에 확정된 삭제·이전을 한 번만 반영합니다. */
export function syncDepartureProjectChanges(
    workspaceId: number, formerId: number, members: WorkspaceMember[], changes: MockDepartureProjectChange[]
) {
    const replacements = new Set<number | string>();
    /** 확인된 삭제와 직접 연결된 후속 대표만 복구 대상으로 허용합니다. */
    const rememberReplacements = (deletion: MockOwnedProjectDeletion) => {
        for (const { replacement } of deletion.primaryReassignments) {
            replacements.add(replacement.creationId ?? replacement.projectId);
        }
    };
    for (const change of changes) {
        if (!isTransferTime(change?.createdAt)) continue;
        const project = findSyncedProject(workspaceId, change);
        const key = change.creationId ?? change.projectId;
        const dependent = replacements.has(key);
        if (change.kind === 'REPLACEMENT_STATE') {
            if (dependent && project && validProjectState(change)) applyLatestState(project, change);
            continue;
        }
        if (change.kind === 'DELETED' && change.formerWorkspaceMemberId !== formerId
            && !(dependent && change.formerWorkspaceMemberId === change.ownerAtDeletion)) continue;
        if (!project) {
            // 기존 탭이 이미 처리한 삭제라면 로컬에서 검증한 이력의 후속 대표만 허용합니다.
            const known = change.kind === 'DELETED' && deletedOwnerships.find(item => item.workspaceId === workspaceId
                && (item.change.creationId ?? item.change.projectId) === key && item.change.createdAt === change.createdAt
                && item.change.formerWorkspaceMemberId === change.formerWorkspaceMemberId);
            if (known) rememberReplacements(known.change);
            continue;
        }
        if (!Array.isArray(change.transfers)) continue;

        const { projectId } = project;
        const received: Omit<StoredProjectOwnerHistory, 'historyId'>[] = [];
        const initial = members.find(member => getProjectMemberId(change.projectId, member.workspaceMemberId)
            === change.transfers[0]?.fromProjectMemberId);
        if (!initial && change.transfers.length) continue;
        let previousMemberId = initial?.workspaceMemberId ?? project.ownerWorkspaceMemberId;
        // 송신 탭의 참여 번호로 순서를 검증하고, 이력은 수신 탭의 프로젝트 번호로 기록합니다.
        for (const step of change.transfers) {
            const actor = members.find(member => member.workspaceMemberId === step?.changedByWorkspaceMemberId);
            const next = members.find(member => getProjectMemberId(change.projectId, member.workspaceMemberId) === step?.toProjectMemberId);
            if (!actor || !next || !isTransferTime(step.changedAt)
                || step.fromProjectMemberId !== getProjectMemberId(change.projectId, previousMemberId)
                || previousMemberId === next.workspaceMemberId) break;
            received.push({
                projectId, fromProjectMemberId: getProjectMemberId(projectId, previousMemberId),
                toProjectMemberId: getProjectMemberId(projectId, next.workspaceMemberId),
                changedByWorkspaceMemberId: actor.workspaceMemberId, changedByName: actor.name, changedAt: step.changedAt
            });
            previousMemberId = next.workspaceMemberId;
        }
        if (received.length !== change.transfers.length) continue;
        const transferred = received.some(item => item.fromProjectMemberId === getProjectMemberId(projectId, formerId));

        // 이미 반영한 구간이 같고 첫 미반영 이력이 현재 소유자로 시작할 때만 이어 붙입니다.
        const known = projectOwnerHistories.filter(item => item.projectId === projectId);
        if (known.length > received.length || !known.every((item, index) =>
            item.fromProjectMemberId === received[index].fromProjectMemberId
            && item.toProjectMemberId === received[index].toProjectMemberId
            && item.changedByWorkspaceMemberId === received[index].changedByWorkspaceMemberId
            && item.changedAt === received[index].changedAt)) continue;
        const pending = received.slice(known.length);
        if (pending.length && pending[0].fromProjectMemberId !== getProjectMemberId(projectId, project.ownerWorkspaceMemberId)) continue;
        // 삭제 신호가 첫 이전보다 먼저 도착해도 현재 소유자부터 삭제 당시까지 이어지는 이력을 검증합니다.
        if (change.kind === 'DELETED') {
            if (previousMemberId !== change.ownerAtDeletion || (!dependent && formerId !== previousMemberId && !transferred)) continue;
            removeProject(projectId, undefined, change, 'remote', members);
            if (!findSyncedProject(workspaceId, change)) rememberReplacements(change);
            continue;
        }
        if (change.kind !== 'TRANSFERRED' || !pending.length || !transferred || !validProjectState(change)
            || !Array.isArray(change.participation) || !isTransferTime(change.joinedAt)) continue;
        const owner = members.find(member => member.userId === change.ownerUserId && member.status === 'ACTIVE');
        if (!owner || owner.workspaceMemberId === formerId || owner.workspaceMemberId !== previousMemberId) continue;
        if (!syncOwnerParticipation({ ...change, projectId }, owner, members)) continue;
        pending.forEach(appendProjectOwnerHistory);
        const { workspaceMemberId, userId, name } = owner;
        const newerState = Date.parse(change.stateChangedAt) > Date.parse(lastStateChange(project));
        if (newerState) stateChangedTimes.set(projectId, change.stateChangedAt);
        replaceProject({
            ...project, ownerWorkspaceMemberId: workspaceMemberId, ownerName: name, updatedAt: change.updatedAt,
            ...(newerState && { status: change.status, statusHistory: change.statusHistory, archivedAt: change.archivedAt }),
            members: [
                ...project.members.filter(member => member.workspaceMemberId !== workspaceMemberId)
                    .map(member => ({ ...member, isOwner: false })),
                { workspaceMemberId, userId, name, active: true, permission: 'EDIT', isOwner: true }
            ]
        }, 'remote');
    }
}

/** 공유 결과물의 중첩 게시물·성과·상태 이력까지 복사합니다. */
function cloneVideoContent(content: ProjectDetail['videoContents'][number]) {
    return {
        ...content,
        connectedProjectIds: [...content.connectedProjectIds],
        primaryProjectHistory: content.primaryProjectHistory.map(history => ({ ...history })),
        currentPerformance: { ...content.currentPerformance },
        cumulativePerformance: { ...content.cumulativePerformance },
        publications: content.publications.map(publication => ({
            ...publication,
            performance: publication.performance ? { ...publication.performance } : null,
            statusHistory: publication.statusHistory.map(history => ({ ...history }))
        }))
    };
}

/** 중첩 배열까지 복사해 API 호출자가 Mock 원본을 직접 수정하지 못하게 합니다. */
function cloneProject(project: ProjectDetail): ProjectDetail {
    return {
        ...project,
        ...readProjectDirectAmounts(project.workspaceId, project.projectId),
        members: project.members.map(member => ({ ...member })),
        statusHistory: project.statusHistory.map(history => ({ ...history })),
        // 결과물은 여러 Project에 표시될 수 있으므로 게시물·성과·상태 이력까지 깊은 복사합니다.
        videoContents: project.videoContents.map(cloneVideoContent)
    };
}

/** 삭제되지 않은 프로젝트 전체를 조회 API와 프로젝트 그룹 집계에 제공합니다. */
export function readProjects(): ProjectDetail[] {
    return projects.map(cloneProject);
}

/** Workspace와 ID가 일치하는 삭제되지 않은 프로젝트를 반환합니다. */
export function readProject(workspaceId: number, projectId: number): ProjectDetail | null {
    const project = projects.find(item => item.workspaceId === workspaceId && item.projectId === projectId);
    return project ? cloneProject(project) : null;
}

/** 두 탭에서 같은 생성 요청을 반영하되 참여·금액·감사 정보는 각 저장소에서 초기화합니다. */
export function insertProject(
    workspaceId: number, project: MockProjectCreation, owner: Pick<WorkspaceMember, 'workspaceMemberId' | 'userId' | 'name'>,
    recovered?: { archivedAt: string | null; statusHistory?: ProjectDetail['statusHistory']; stateChangedAt?: string },
    source: ProjectChangeSource | null = 'local'
): ProjectDetail {
    const { name, workspaceMemberId, userId } = owner;
    const created: ProjectDetail = {
        projectId: nextProjectId++, workspaceId, title: project.title, content: project.content,
        channelId: project.channelId, channelName: project.channelName, projectGroupId: project.projectGroupId,
        projectGroupName: project.projectGroupName, videoType: project.videoType, status: project.status,
        ownerWorkspaceMemberId: workspaceMemberId, ownerName: name, dueDate: project.dueDate,
        plannedUploadDate: project.plannedUploadDate, archivedAt: recovered?.archivedAt ?? null, updatedAt: project.createdAt,
        taskCount: 0, completedTaskCount: 0, isParticipant: true,
        workerAmount: '0.00', directExpenseAmount: '0.00', directRevenueAmount: '0.00',
        members: [{ workspaceMemberId, userId, name, permission: 'EDIT', active: true, isOwner: true }],
        statusHistory: recovered?.statusHistory ?? [{ status: project.status, changedAt: project.createdAt, changedByName: name }],
        videoContents: []
    };
    creationIds.set(created.projectId, project.creationId);
    if (recovered?.stateChangedAt) stateChangedTimes.set(created.projectId, recovered.stateChangedAt);
    projects = [...projects, cloneProject(created)];
    // 나중에 열린 탭에서는 직전 소유자의 과거 참여 시점과 처리자를 추측하지 않습니다.
    if (recovered) initializeExistingProjectMemberRecords(created);
    else initializeCreatedProjectMemberRecords(created);
    // 삭제로 새 대표를 복구한 경우에는 공유 영상까지 연결한 후 한 번만 알립니다.
    if (source) notifyProjectChange(null, created, source);
    return cloneProject(created);
}

/** 삭제 이력까지 식별자를 유지해 지연·중복 수신으로 삭제된 프로젝트를 되살리지 않습니다. */
export function hasProjectCreation(creationId: string) {
    return Array.from(creationIds.values()).includes(creationId);
}

/** 프로젝트의 최신 전체 상태를 교체합니다. */
export function replaceProject(project: ProjectDetail, source: ProjectChangeSource = 'local') {
    const previous = projects.find(item => item.projectId === project.projectId);
    if (previous && previous.projectGroupId !== project.projectGroupId) {
        groupChangedTimes.set(project.projectId, project.updatedAt);
    }
    if (source === 'local' && previous && (previous.status !== project.status || previous.archivedAt !== project.archivedAt)) {
        stateChangedTimes.set(project.projectId, project.updatedAt);
    }
    projects = projects.map(item => item.projectId === project.projectId ? cloneProject(project) : item);
    // 비공개 영상의 마지막 후보를 보관하거나 복원하면 다른 탭의 삭제 가능 여부도 바뀝니다.
    if (previous && previous.archivedAt !== project.archivedAt) project.videoContents.forEach(trackPrivatePrimary);
    if (previous) notifyProjectChange(previous, project, source);
}

/** 탭별 신규 영상의 번호 충돌을 구분하고 다음 변경의 버전을 고정합니다. */
export function videoIdentity(content: ProjectDetail['videoContents'][number]) {
    return {
        videoContentId: content.videoContentId, videoCreationId: videoCreationIds.get(content.videoContentId),
        version: content.version + 1
    };
}

export type MockVideoLink = ReturnType<typeof videoIdentity> & {
    anchor: ProjectIdentity;
    target: ProjectIdentity;
    connected: boolean;
};

/** 영상·게시물·수익 데이터는 탭 외부로 보내지 않고, 연결할 두 프로젝트와 영상의 동일성만 전달합니다. */
export function videoLinkChange(
    anchor: ProjectDetail, target: ProjectDetail, content: ProjectDetail['videoContents'][number], connected: boolean
): MockVideoLink {
    return {
        anchor: projectIdentity(anchor), target: projectIdentity(target), ...videoIdentity(content), connected
    };
}

/** 연결과 해제는 원본 영상과 모든 공유 사본에 한 번만 적용합니다. */
export function applyVideoLink(
    anchor: ProjectDetail, target: ProjectDetail, change: MockVideoLink, source: ProjectChangeSource
) {
    const { videoContentId, videoCreationId, connected, version } = change;
    const content = anchor.videoContents.find(item => item.videoContentId === videoContentId);
    const key = `${videoContentId}:${target.projectId}`;
    if (!content || videoCreationIds.get(videoContentId) !== videoCreationId || typeof connected !== 'boolean'
        || !Number.isSafeInteger(version) || version <= (videoLinkVersions.get(key) ?? 0)
        || (!connected && content.primaryProjectId === target.projectId)) return;
    // 해제가 연결보다 먼저 도착해도 뒤늦은 연결로 조회 권한이 복구되지 않게 합니다.
    videoLinkVersions.set(key, version);
    if (content.connectedProjectIds.includes(target.projectId) === connected) {
        if (version > content.version) replaceVideoContent(videoContentId, { ...content, version }, source);
        return;
    }
    const connectedProjectIds = connected ? [...content.connectedProjectIds, target.projectId]
        : content.connectedProjectIds.filter(id => id !== target.projectId);
    const next = { ...content, connectedProjectIds, version: Math.max(version, content.version + 1) };
    const affected = projects.filter(item => item.projectId === target.projectId || content.connectedProjectIds.includes(item.projectId));
    replaceVideoContent(videoContentId, next);
    if (connected) linkVideoContentToProject(target.projectId, next);
    else unlinkVideoContentFromProject(target.projectId, videoContentId);
    for (const before of affected) notifyProjectChange(before, readProject(before.workspaceId, before.projectId), source);
}

/** 공유 VideoContent를 참조하는 모든 Project 복사본을 함께 교체해 Mock의 N:M 관계를 일관되게 유지합니다. */
export function replaceVideoContent(
    videoContentId: number, nextContent: ProjectDetail['videoContents'][number], source?: ProjectChangeSource
) {
    const before = projects;
    projects = projects.map(project => {
        if (!project.videoContents.some(content => content.videoContentId === videoContentId)) return project;
        const videoContents = project.videoContents.map(content => (
            content.videoContentId === videoContentId ? nextContent : content
        ));
        return cloneProject({ ...project, videoContents, updatedAt: new Date().toISOString() });
    });
    // 연결과 삭제는 여러 저장 단계를 마친 호출부에서 알립니다.
    trackPrivatePrimary(nextContent);
    if (source) before.forEach((project, index) => {
        if (project !== projects[index]) notifyProjectChange(project, projects[index], source);
    });
}

/** 게시 이력이 없는 단일 연결 결과물을 모든 Project 복사본에서 물리적으로 제거합니다. */
export function deleteVideoContent(videoContentId: number) {
    projects = projects.map(project => {
        if (!project.videoContents.some(content => content.videoContentId === videoContentId)) return project;
        return cloneProject({
            ...project,
            videoContents: project.videoContents.filter(content => content.videoContentId !== videoContentId),
            updatedAt: new Date().toISOString()
        });
    });
}

/** 검증된 공유 결과물을 대상 Project 상세에 연결합니다. */
export function linkVideoContentToProject(projectId: number, content: ProjectDetail['videoContents'][number]) {
    projects = projects.map(project => {
        if (project.projectId !== projectId || project.videoContents.some(item => item.videoContentId === content.videoContentId)) {
            return project;
        }
        return cloneProject({
            ...project,
            videoContents: [...project.videoContents, content],
            updatedAt: new Date().toISOString()
        });
    });
}

/** 대표·마지막 연결 검증을 마친 결과물을 대상 Project 상세에서 해제합니다. */
export function unlinkVideoContentFromProject(projectId: number, videoContentId: number) {
    projects = projects.map(project => project.projectId !== projectId
        ? project
        : cloneProject({
            ...project,
            videoContents: project.videoContents.filter(content => content.videoContentId !== videoContentId),
            updatedAt: new Date().toISOString()
        }));
}

/** Workspace 안에서 중복 게시물과 공유 결과물을 검증할 수 있도록 고유 VideoContent 목록을 반환합니다. */
export function readWorkspaceVideoContents(workspaceId: number) {
    const contents = new Map<number, ProjectDetail['videoContents'][number]>();
    projects.filter(project => project.workspaceId === workspaceId).forEach(project => {
        project.videoContents.forEach(content => contents.set(content.videoContentId, content));
    });
    return [...contents.values()].map(cloneVideoContent);
}

/** 삭제와 함께 확정된 대표 프로젝트 변경을 같은 시각과 표시명으로 양쪽 탭에 기록합니다. */
export function projectDeletionChange(
    project: ProjectDetail, confirmed = new Map<number, ProjectDetail>(), changedByName = 'SYSTEM'
): MockOwnedProjectDeletion {
    const changedAt = new Date().toISOString();
    const primaryReassignments: MockOwnedProjectDeletion['primaryReassignments'] = [];
    for (const content of project.videoContents) {
        const replacement = confirmed.get(content.videoContentId);
        if (!replacement) continue;
        const owner = replacement.members.find(item => item.workspaceMemberId === replacement.ownerWorkspaceMemberId);
        primaryReassignments.push({
            videoContentId: content.videoContentId, version: content.version + 1,
            replacement: projectStateChange(replacement, lastStateChange(replacement)),
            videoCreationId: videoCreationIds.get(content.videoContentId), creation: readProjectCreation(replacement),
            ownerWorkspaceMemberId: replacement.ownerWorkspaceMemberId, ownerUserId: owner?.userId ?? 0,
            history: {
                fromProjectId: project.projectId, toProjectId: replacement.projectId,
                fromProjectName: project.title, toProjectName: replacement.title,
                fromProjectGroupId: project.projectGroupId, toProjectGroupId: replacement.projectGroupId,
                fromProjectGroupName: project.projectGroupName, toProjectGroupName: replacement.projectGroupName,
                changedByName, changedAt, reasonType: 'CONNECTION_CORRECTION', reason: '성과 집계 프로젝트 삭제에 따른 이전'
            }
        });
    }
    return {
        kind: 'DELETED', ...projectIdentity(project), formerWorkspaceMemberId: project.ownerWorkspaceMemberId,
        ownerAtDeletion: project.ownerWorkspaceMemberId, primaryReassignments,
        transfers: projectOwnerTransferChange(project)?.transfers ?? []
    };
}

/** 원본을 바꾸기 전에 모든 대표의 식별자와 복구 가능 여부를 확인합니다. */
function preparePrimaryReassignments(project: ProjectDetail, deletion: MockOwnedProjectDeletion, members: WorkspaceMember[]) {
    const recoveries = new Map<string, { creation: MockProjectCreation; owner: WorkspaceMember; state: MockProjectState }>();
    const states = new Map<number, MockProjectState>();
    const entries = new Map<number, MockOwnedProjectDeletion['primaryReassignments'][number]>();
    for (const entry of deletion.primaryReassignments) {
        if (!validProjectState(entry?.replacement) || entry.replacement.archivedAt !== null
            || !isTransferTime(entry.history?.changedAt) || Date.parse(entry.replacement.stateChangedAt) > Date.parse(entry.history.changedAt)
            || entry.history.fromProjectId !== deletion.projectId || entry.history.toProjectId !== entry.replacement.projectId
            || entry.history.reasonType !== 'CONNECTION_CORRECTION' || typeof entry.history.changedByName !== 'string'
            || typeof entry.history.fromProjectName !== 'string' || typeof entry.history.toProjectName !== 'string'
            || !Number.isSafeInteger(entry.version) || entry.version < 1 || entries.has(entry.videoContentId)) return null;
        // 탭별 신규 영상은 숫자 ID가 같아도 별개입니다. 연결하지 않은 영상은 원래 프로젝트 이력에만 남깁니다.
        if (videoCreationIds.get(entry.videoContentId) !== entry.videoCreationId) continue;
        const content = project.videoContents.find(item => item.videoContentId === entry.videoContentId);
        if (!content || content.primaryProjectId !== project.projectId) return null;
        const replacement = findSyncedProject(project.workspaceId, entry.replacement);
        if (replacement) {
            if (replacement.projectId === project.projectId) return null;
            // 이탈 뒤 연 탭은 보관 해제 알림을 놓칠 수 있습니다. 삭제 후 다시 보관했다면 최신 상태를 유지합니다.
            if (Date.parse(entry.replacement.stateChangedAt) > Date.parse(lastStateChange(replacement))) {
                states.set(replacement.projectId, entry.replacement);
            }
        } else {
            const { creation, replacement: ref } = entry;
            const owner = members.find(item => item.workspaceMemberId === entry.ownerWorkspaceMemberId
                && item.userId === entry.ownerUserId && item.status === 'ACTIVE');
            if (!owner || !creation || !validProjectSnapshot(creation) || !ref.creationId || hasProjectCreation(ref.creationId)
                || creation.creationId !== ref.creationId || creation.createdAt !== ref.createdAt || creation.status !== ref.status) return null;
            recoveries.set(ref.creationId, { creation, owner, state: ref });
        }
        entries.set(entry.videoContentId, entry);
    }
    // 수신 탭에만 남은 연결이 있으면 대표 변경을 생략한 채 원본만 삭제하지 않습니다.
    for (const content of project.videoContents) {
        if (content.primaryProjectId === project.projectId && !entries.has(content.videoContentId)
            && activePrimaryProjectIds(project.workspaceId, project.projectId, content.connectedProjectIds).length) return null;
    }
    return { entries, recoveries, states };
}

/** 대표 변경을 탭별 프로젝트 번호로 환산하고 각 탭의 게시물과 성과 원본을 유지합니다. */
function applyPrimaryReassignments(
    project: ProjectDetail, plan: NonNullable<ReturnType<typeof preparePrimaryReassignments>>
) {
    const affected = new Map<number, ProjectDetail | null>();
    for (const { creation, owner, state } of plan.recoveries.values()) {
        const created = insertProject(project.workspaceId, creation, owner, state, null);
        affected.set(created.projectId, null);
    }
    // 모든 재지정 검증이 끝난 뒤에만 상태를 반영하고 영상 연결까지 마친 후 구독자에게 알립니다.
    if (plan.states.size) {
        projects = projects.map(current => {
            const state = plan.states.get(current.projectId);
            if (!state) return current;
            affected.set(current.projectId, current);
            stateChangedTimes.set(current.projectId, state.stateChangedAt);
            return { ...current, status: state.status, statusHistory: state.statusHistory, archivedAt: state.archivedAt };
        });
        for (const previous of affected.values()) previous?.videoContents.forEach(trackPrivatePrimary);
    }
    for (const content of project.videoContents) {
        const entry = plan.entries.get(content.videoContentId);
        if (!entry) continue;
        const toProjectId = findSyncedProject(project.workspaceId, entry.replacement)!.projectId;
        const updated = {
            ...content, primaryProjectId: toProjectId, version: Math.max(entry.version, content.version + 1),
            connectedProjectIds: [...new Set([...content.connectedProjectIds, toProjectId])],
            primaryProjectHistory: [...content.primaryProjectHistory, {
                ...entry.history, fromProjectId: project.projectId, toProjectId
            }]
        };
        for (const item of projects) {
            if (item.projectId !== project.projectId && updated.connectedProjectIds.includes(item.projectId)
                && !affected.has(item.projectId)) affected.set(item.projectId, item);
        }
        linkVideoContentToProject(toProjectId, updated);
        replaceVideoContent(content.videoContentId, updated);
    }
    return affected;
}

/** 논리 삭제된 프로젝트를 일반 조회 경계 밖으로 이동하고 삭제 시점 Channel 표시명을 보존합니다. */
export function removeProject(
    projectId: number,
    channelNameAtDeletion?: string,
    deletion?: MockOwnedProjectDeletion,
    source: ProjectChangeSource = 'local',
    members: WorkspaceMember[] = []
) {
    const original = projects.find(project => project.projectId === projectId);
    if (!original) return;
    const change = deletion ?? projectDeletionChange(original);
    if (!Array.isArray(change.primaryReassignments)) return;
    const plan = preparePrimaryReassignments(original, change, members);
    if (!plan) return;
    const affected = applyPrimaryReassignments(original, plan);
    const target = projects.find(project => project.projectId === projectId);
    if (target) {
        // 이전한 뒤 삭제한 경우에도 아직 이전 전 상태인 다른 탭에서 소유 의무가 남지 않게 합니다.
        for (const member of target.members) {
            const formerProjectMemberId = getProjectMemberId(projectId, member.workspaceMemberId);
            if (!member.isOwner && !hasTransferredProject(projectId, formerProjectMemberId)) continue;
            deletedOwnerships.push({
                workspaceId: target.workspaceId, userId: member.userId,
                change: { ...change, formerWorkspaceMemberId: member.workspaceMemberId }
            });
        }
        // 일반 조회에서 제거한 뒤에도 공통 원장의 직접 항목과 정산 집계에 연결할 출처를 보존합니다.
        deletedProjectFinance = [...deletedProjectFinance, {
            projectId: target.projectId,
            identity: projectIdentity(target),
            workspaceId: target.workspaceId,
            title: target.title,
            channelId: target.channelId,
            channelName: channelNameAtDeletion ?? target.channelName,
            projectGroupId: target.projectGroupId,
            projectGroupName: target.projectGroupName,
            status: target.status,
            archivedAt: target.archivedAt,
            workerAmount: target.workerAmount,
            // 활성 집계에서는 제외하지만 결과물과 게시 이력은 논리 삭제 이력 안에 보존합니다.
            videoContents: target.videoContents
        }];
    }
    projects = projects.filter(project => project.projectId !== projectId);
    target?.videoContents.forEach(trackPrivatePrimary);
    if (target) notifyProjectChange(target, null, source);
    for (const [id, before] of affected) {
        const after = projects.find(item => item.projectId === id);
        if (after) notifyProjectChange(before, after, source);
    }
}

/** 분석 화면이 삭제 당시 필터 속성과 보존 재무 출처를 Workspace 단위로 조회하도록 깊은 복사본을 제공합니다. */
export function readDeletedProjectFinance(workspaceId: number): DeletedProjectFinance[] {
    return deletedProjectFinance
        .filter(project => project.workspaceId === workspaceId)
        .map(({ identity: _identity, projectGroupName: _groupName, ...project }) => ({
            ...project,
            videoContents: project.videoContents.map(cloneVideoContent)
        }));
}

/** 삭제 프로젝트의 보존 재무 금액을 ProjectGroup 실제 집계에 제공합니다. */
export function readDeletedProjectFinanceByGroup(projectGroupId: number) {
    return deletedProjectFinance
        .filter(project => project.projectGroupId === projectGroupId)
        .map(({ identity: _identity, projectGroupName: _groupName, ...project }) =>
            ({ ...project, ...readProjectDirectAmounts(project.workspaceId, project.projectId) }));
}

/** 통합 재무 목록의 삭제된 프로젝트 출처를 조회합니다. */
export function readDeletedProjectSource(workspaceId: number, projectId: number) {
    return deletedProjectFinance.find(item => item.workspaceId === workspaceId && item.projectId === projectId)?.title;
}

/** 일괄 연결을 모두 반영한 뒤 구독자에게 알려 대표 후보와 그룹별 권한을 같은 기준으로 계산합니다. */
export function setProjectGroup(
    projectIds: readonly number[], projectGroupId: number | null, projectGroupName: string | null,
    changedAt: string, source: ProjectChangeSource
) {
    const ids = new Set(projectIds);
    const before = projects;
    projects = projects.map(project => {
        if (!ids.has(project.projectId) || (groupChangedTimes.get(project.projectId) ?? '') >= changedAt) return project;
        // 이름만 바뀌었을 때 배정 시각까지 갱신하면 재가입으로 뒤늦게 받은 연결 해제가 무시됩니다.
        if (project.projectGroupId === projectGroupId && project.projectGroupName !== projectGroupName) {
            return { ...project, projectGroupName, updatedAt: changedAt };
        }
        groupChangedTimes.set(project.projectId, changedAt);
        return { ...project, projectGroupId, projectGroupName, updatedAt: changedAt };
    });
    before.forEach((previous, index) => {
        if (previous !== projects[index]) notifyProjectChange(previous, projects[index], source);
    });
}

/** 비삭제 프로젝트 소유 수를 반환해 제작팀 이탈·제외를 사전에 차단합니다. */
export function countOwnedProjects(workspaceId: number, workspaceMemberId: number): number {
    return projects.filter(project => project.workspaceId === workspaceId && project.ownerWorkspaceMemberId === workspaceMemberId).length;
}

/** 이탈 직전 본인이 넘긴 프로젝트에 현재 제작팀의 활성 EDIT 소유자가 남아 있는지 확인합니다. */
export function hasValidTransferredOwners(
    workspaceId: number, formerId: number, members: Pick<WorkspaceMember, 'workspaceMemberId' | 'userId' | 'status'>[]
): boolean {
    return projects.every(project => {
        if (project.workspaceId !== workspaceId) return true;
        const formerProjectMemberId = getProjectMemberId(project.projectId, formerId);
        if (!hasTransferredProject(project.projectId, formerProjectMemberId)) return true;
        const owner = project.members.find(item => item.workspaceMemberId === project.ownerWorkspaceMemberId);
        return owner?.active && owner.isOwner && owner.permission === 'EDIT' && members.some(member =>
            member.workspaceMemberId === owner.workspaceMemberId && member.userId === owner.userId && member.status === 'ACTIVE'
        );
    });
}

/** 제작팀 이탈 영향 조회에 필요한 소유 Project와 현재 참여·미완료 담당 수를 계산합니다. */
export function readWorkspaceDepartureProjectImpact(
    workspaceId: number,
    workspaceMemberId: number,
    activeWorkspaceMemberIds: ReadonlySet<number>
) {
    const workspaceProjects = projects.filter(project => project.workspaceId === workspaceId);
    const ownedProjects = workspaceProjects
        .filter(project => project.ownerWorkspaceMemberId === workspaceMemberId)
        .map(project => ({
            projectId: project.projectId,
            title: project.title,
            status: project.status,
            archived: project.archivedAt !== null,
            // 현재 제작팀에 남아 있는 ACTIVE EDIT 참여자만 소유권 이전 후보로 계산합니다.
            transferableMemberCount: project.members.filter(member => (
                member.workspaceMemberId !== workspaceMemberId
                && member.active
                && member.permission === 'EDIT'
                && activeWorkspaceMemberIds.has(member.workspaceMemberId)
            )).length
        }));
    const activeParticipations = workspaceProjects.filter(project => (
        project.members.some(member => (
            member.workspaceMemberId === workspaceMemberId && member.active
        ))
    ));

    return {
        ownedProjects,
        activeProjectParticipationCount: activeParticipations.length,
        // Task API가 구현되기 전에는 Project Member Mock 메타의 기존 담당 수를 합산합니다.
        incompleteAssignedTaskCount: activeParticipations.reduce((total, project) => (
            total + (readProjectMemberMeta(project.projectId, workspaceMemberId)
                ?.incompleteTaskCount ?? 0)
        ), 0)
    };
}

/** 제작팀 제외 시 남아 있는 프로젝트 참여를 비활성화합니다. */
export function deactivateProjectMemberships(workspaceId: number, workspaceMemberId: number, changedByName = 'SYSTEM', changedByWorkspaceMemberId: number | null = null, changedAt = new Date().toISOString()) {
    const before = projects;
    projects = projects.map(project => {
        if (project.workspaceId !== workspaceId) return project;
        const target = project.members.find(member => member.workspaceMemberId === workspaceMemberId && member.active);
        if (!target) return project;

        // Workspace 이탈도 Project Member의 동일 ID와 담당 이력을 보존한 채 LEFT 사건으로 남깁니다.
        const projectMemberId = getProjectMemberId(project.projectId, workspaceMemberId);
        const meta = readProjectMemberMeta(project.projectId, workspaceMemberId);
        if (meta) saveProjectMemberMeta({ ...meta, leftAt: changedAt });
        appendProjectMemberHistory({
            projectMemberId,
            eventType: 'LEFT',
            fromPermission: target.permission,
            toPermission: target.permission,
            fromActive: true,
            toActive: false,
            changeSource: 'WORKSPACE_MEMBERSHIP',
            changedByWorkspaceMemberId,
            changedByName,
            changedAt
        });
        return {
            ...project,
            members: project.members.map(member => member.workspaceMemberId === workspaceMemberId
                ? { ...member, active: false }
                : member)
        };
    });
    projects.forEach((project, index) => {
        if (project !== before[index]) notifyProjectChange(before[index], project);
    });
}
