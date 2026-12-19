import type { ProjectStatus } from './projectGroup';
import type { UserRole } from './auth';
import type { WorkspaceMemberStatus } from './workspaceSettings';

export type ProjectVideoType = 'LONG' | 'SHORTS';
export type ProjectRevenueOption = 'DEFAULT' | 'CUSTOM' | 'DISABLED';
export type YouTubePublicationStatus = 'CURRENT' | 'SUPERSEDED' | 'REMOVED';
export const PUBLICATION_STATUS_LABEL = { CURRENT: '게시 중', SUPERSEDED: '대체됨', REMOVED: '게시 종료' } as const;
export type YouTubeRemovalReason = 'UNAVAILABLE' | 'INCORRECT';
export type PrimaryProjectChangeReasonType =
    | 'MERGED'
    | 'CONNECTION_CORRECTION'
    | 'PERFORMANCE_ATTRIBUTION'
    | 'OTHER';
export type PerformanceCompleteness = 'COMPLETE' | 'PARTIAL' | 'UNAVAILABLE';
export type ProjectMemberPermission = 'EDIT' | 'VIEW';
export type ProjectMemberAuditEvent =
    | 'BASELINE'
    | 'JOINED'
    | 'REJOINED'
    | 'PERMISSION_CHANGED'
    | 'LEFT';
export type ProjectAccessRole =
    | 'PROJECT_OWNER'
    | 'PROJECT_EDITOR'
    | 'PROJECT_VIEWER'
    | 'WORKSPACE_ADMIN'
    | 'WORKSPACE_OWNER';

export type ProjectMemberSummary = {
    projectMemberId?: number;
    workspaceMemberId: number;
    userId: number;
    name: string;
    permission: ProjectMemberPermission;
    active: boolean;
    isOwner: boolean;
};

export type ProjectMemberItem = ProjectMemberSummary & {
    projectMemberId: number;
    email: string;
    professionalRoles: UserRole[];
    workspaceMemberStatus: WorkspaceMemberStatus;
    joinedAt: string;
    leftAt: string | null;
    incompleteTaskCount: number;
};

export type ProjectMemberCandidate = {
    workspaceMemberId: number;
    projectMemberId: number | null;
    name: string;
    email: string;
    professionalRoles: UserRole[];
    rejoining: boolean;
    incompleteTaskCount: number;
};

export type ProjectMemberHistoryItem = {
    historyId: number;
    eventType: ProjectMemberAuditEvent | 'OWNER_ASSIGNED' | 'OWNER_RELEASED';
    label: string;
    fromPermission: ProjectMemberPermission | null;
    toPermission: ProjectMemberPermission | null;
    changeSource: 'SYSTEM' | 'PROJECT_MEMBER_MANAGEMENT' | 'WORKSPACE_MEMBERSHIP';
    changedByName: string;
    changedAt: string;
};

export type ProjectMemberListData = {
    version?: number;
    projectId: number;
    projectTitle: string;
    channelName: string;
    ownerName: string;
    status: ProjectStatus;
    archived: boolean;
    canManage: boolean;
    activeMembers: ProjectMemberItem[];
    inactiveMembers: ProjectMemberItem[];
};

export type ProjectStatusHistory = {
    status: ProjectStatus;
    changedAt: string;
    changedByName: string;
};

export type VideoPerformance = {
    viewCount: number;
    likeCount: number;
    commentCount: number;
    syncStatus: 'SUCCESS' | 'ERROR';
    lastAttemptedAt: string | null;
    lastSuccessAt: string | null;
    lastErrorMessage: string | null;
};

export type YouTubePublicationStatusHistory = {
    fromStatus: YouTubePublicationStatus | null;
    toStatus: YouTubePublicationStatus;
    fromRemovalReason: YouTubeRemovalReason | null;
    toRemovalReason: YouTubeRemovalReason | null;
    relatedPublicationId: number | null;
    changedByName: string;
    changedAt: string;
    reason: string | null;
};

export type YouTubePublication = {
    publicationId: number;
    channelId: number;
    channelName: string;
    youtubeVideoId: string;
    youtubeVideoUrl: string;
    lifecycleStatus: YouTubePublicationStatus;
    removalReason: YouTubeRemovalReason | null;
    supersededByPublicationId: number | null;
    revenueOption: ProjectRevenueOption;
    appliedRate: string;
    publishedAt: string | null;
    createdAt: string;
    performance: VideoPerformance | null;
    statusHistory: YouTubePublicationStatusHistory[];
    version: number;
};

export type PerformanceAggregate = {
    viewCount: number;
    likeCount: number;
    commentCount: number;
    estimatedRevenue: string;
    completeness: PerformanceCompleteness;
    includedPublicationCount: number;
    missingPublicationCount: number;
};

export type PrimaryProjectHistory = {
    fromProjectId: number | null;
    toProjectId: number;
    fromProjectName: string | null;
    toProjectName: string;
    fromProjectGroupId: number | null;
    toProjectGroupId: number | null;
    fromProjectGroupName: string | null;
    toProjectGroupName: string | null;
    changedByName: string;
    changedAt: string;
    reasonType: PrimaryProjectChangeReasonType;
    reason: string | null;
};

export type VideoContent = {
    videoContentId: number;
    title: string;
    videoType: ProjectVideoType;
    primaryProjectId: number;
    connectedProjectIds: number[];
    primaryProjectHistory: PrimaryProjectHistory[];
    publications: YouTubePublication[];
    currentPerformance: PerformanceAggregate;
    cumulativePerformance: PerformanceAggregate;
    version: number;
};

export type VideoContentProjectCandidate = {
    projectId: number;
    title: string;
    projectGroupId: number | null;
    projectGroupName: string | null;
    archived: boolean;
    connected: boolean;
    primary: boolean;
    canManage: boolean;
};

/** 중복 YouTube 동영상 오류에서 현재 사용자가 이동할 수 있는 기존 등록 위치입니다. */
export type DuplicateYouTubeVideoLocation =
    | {
        canAccess: true;
        videoContentId: number;
        contentTitle: string;
        projectId: number;
        projectTitle: string;
        channelName: string;
    }
    | {
        canAccess: false;
    };

export type DefaultRateChangeImpactItem = {
    publicationId: number;
    channelId: number;
    channelName: string;
    rateWillChange: true;
    currentRate?: string;
    nextRate?: string;
    estimatedRevenueDelta?: string;
};

export type DefaultRateChangeConfirmation = {
    confirmationToken: string;
    expiresAt: string;
    impacts: DefaultRateChangeImpactItem[];
};

export type ProjectSummary = {
    version?: number;
    projectId: number;
    title: string;
    content: string | null;
    channelId: number;
    channelName: string;
    projectGroupId: number | null;
    projectGroupName: string | null;
    videoType: ProjectVideoType;
    status: ProjectStatus;
    ownerName: string;
    dueDate: string | null;
    plannedUploadDate: string | null;
    archivedAt: string | null;
    updatedAt: string;
    taskCount: number;
    completedTaskCount: number;
    isParticipant: boolean;
};

export type ProjectDetail = ProjectSummary & {
    workspaceId: number;
    ownerWorkspaceMemberId: number;
    workerAmount: string;
    directExpenseAmount: string;
    directRevenueAmount: string;
    members: ProjectMemberSummary[];
    statusHistory: ProjectStatusHistory[];
    videoContents: VideoContent[];
};

export type ProjectListPage = {
    items: ProjectListItem[];
    page: number;
    pageSize: number;
    totalCount: number;
    totalPages: number;
};

export type ProjectListItem = ProjectSummary & {
    myAccessRole: ProjectAccessRole;
    currentPerformance: PerformanceAggregate;
};

// 역할별 API 응답은 내부 저장 모델과 달리 관리자 전용 재무 필드를 생략할 수 있습니다.
export type PerformanceAggregateResponse = Omit<PerformanceAggregate, 'estimatedRevenue'> & {
    estimatedRevenue?: string;
};

export type YouTubePublicationResponse = Omit<YouTubePublication, 'revenueOption' | 'appliedRate' | 'performance'> & {
    performance: (Omit<VideoPerformance, 'viewCount' | 'likeCount' | 'commentCount'> & {
        viewCount: number | null;
        likeCount: number | null;
        commentCount: number | null;
    }) | null;
    revenueOption?: ProjectRevenueOption;
    appliedRate?: string;
};

export type VideoContentResponse = Omit<VideoContent, 'primaryProjectId' | 'publications' | 'currentPerformance' | 'cumulativePerformance'> & {
    primaryProjectId: number | null;
    connectedProjectCount: number;
    publications: YouTubePublicationResponse[];
    currentPerformance?: PerformanceAggregateResponse;
    cumulativePerformance?: PerformanceAggregateResponse;
};

export type ProjectDetailResponse = Omit<ProjectDetail, 'workerAmount' | 'directExpenseAmount' | 'directRevenueAmount' | 'videoContents'> & {
    workerAmount?: string;
    directExpenseAmount?: string;
    directRevenueAmount?: string;
    videoContents: VideoContentResponse[];
};

export type ProjectListItemResponse = Omit<ProjectListItem, 'currentPerformance'> & {
    currentPerformance?: PerformanceAggregateResponse;
};

export type ProjectListPageResponse = Omit<ProjectListPage, 'items'> & {
    items: ProjectListItemResponse[];
};
