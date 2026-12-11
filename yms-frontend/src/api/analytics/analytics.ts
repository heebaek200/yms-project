import type {
    ProjectDetail,
    VideoContent,
    YouTubePublication
} from '../../types/project';
import type {
    ProjectGroupStatus,
    ProjectStatus
} from '../../types/projectGroup';
import {
    calculateRevenueCostRatio,
    calculateRoi,
    multiplyIntegerByDecimal,
    subtractMoney,
    sumDecimal,
    sumMoney
} from '../../utils/decimal';
import {
    readFinancialEntries,
    type StoredFinancialEntry
} from '../finance/financialStore';
import { readProjectGroups } from '../projectGroups/projectGroupStore';
import {
    readDeletedProjectFinance,
    readProjects,
    type DeletedProjectFinance
} from '../projects/projectStore';
import {
    readStoredProjectTasks,
    type StoredProjectTask
} from '../projects/projectTaskStore';
import type {
    ApiFailureResponse,
    ApiResponse
} from '../types';
import { readWorkspaceChannels } from '../workspaces/channels';
import { findActiveWorkspaceMemberByUserId } from '../workspaces/members';

export type AnalyticsScopeType = 'PROJECT' | 'PROJECT_GROUP';

export type AnalyticsQuery = {
    scopeType: AnalyticsScopeType;
    startDate?: string;
    endDate?: string;
    channelId?: number;
    projectGroupId?: number;
    projectId?: number;
    projectStatus?: ProjectStatus;
};

export type AnalyticsFinancial = {
    actualCost: string;
    actualRevenue: string;
    profit: string;
    roi: string | null;
    revenueCostRatio: string | null;
};

export type AnalyticsRevenueTotal = {
    revenueType: string;
    amount: string;
};

export type AnalyticsPerformanceAggregate = {
    viewCount: number | null;
    likeCount: number | null;
    commentCount: number | null;
    estimatedPlatformRevenue: string | null;
    completeness: 'COMPLETE' | 'PARTIAL' | 'UNAVAILABLE';
    includedPublicationCount: number;
    missingPublicationCount: number;
};

export type AnalyticsContentMetrics = {
    current: AnalyticsPerformanceAggregate;
    cumulative: AnalyticsPerformanceAggregate;
};

export type AnalyticsProjectRow = {
    projectId: number;
    title: string;
    channelId: number;
    channelName: string;
    projectGroupId: number | null;
    status: ProjectStatus;
    archived: boolean;
    deleted: boolean;
    financial: AnalyticsFinancial;
    contentMetrics: AnalyticsContentMetrics | null;
};

export type AnalyticsGroupDirectFinancial = {
    actualCost: string;
    actualRevenue: string;
    includedInTotals: boolean;
};

export type AnalyticsProjectGroupRow = {
    projectGroupId: number;
    name: string;
    status: ProjectGroupStatus;
    financial: AnalyticsFinancial;
    contentMetrics: AnalyticsContentMetrics;
    directFinancial: AnalyticsGroupDirectFinancial;
};

export type AnalyticsPublicationSync = {
    publicationId: number;
    projectId: number;
    videoContentId: number;
    youtubeVideoId: string;
    contentTitle: string;
    channelName: string;
    lifecycleStatus: 'CURRENT' | 'SUPERSEDED' | 'REMOVED';
    syncStatus: 'SUCCESS' | 'ERROR' | null;
    lastSuccessAt: string | null;
    lastAttemptedAt: string | null;
    lastErrorMessage: string | null;
};

export type AnalyticsData = {
    scopeType: AnalyticsScopeType;
    financial: AnalyticsFinancial;
    revenueByType: AnalyticsRevenueTotal[];
    contentMetrics: AnalyticsContentMetrics;
    projects: AnalyticsProjectRow[];
    projectGroups: AnalyticsProjectGroupRow[];
    publicationSync: AnalyticsPublicationSync[];
};

export type AnalyticsTargets = {
    channels: Array<{
        channelId: number;
        name: string;
    }>;
    projectGroups: Array<{
        projectGroupId: number;
        name: string;
    }>;
    projects: Array<{
        projectId: number;
        title: string;
        channelId: number;
        projectGroupId: number | null;
        status: ProjectStatus;
        deleted: boolean;
        archived: boolean;
    }>;
};

export type AnalyticsMockScenario = 'SUCCESS' | 'SERVER_ERROR';

type ProjectSource = {
    projectId: number;
    workspaceId: number;
    title: string;
    channelId: number;
    channelName: string;
    projectGroupId: number | null;
    status: ProjectStatus;
    archivedAt: string | null;
    videoContents: VideoContent[];
    deleted: boolean;
};

type AnalyticsStoreSnapshot = {
    entries: StoredFinancialEntry[];
    tasks: StoredProjectTask[];
    channelNames: ReadonlyMap<number, string>;
};

type ProjectCalculation = {
    source: ProjectSource;
    row: AnalyticsProjectRow;
    revenueEntries: StoredFinancialEntry[];
    publicationSync: AnalyticsPublicationSync[];
};

const PROJECT_STATUSES = new Set<ProjectStatus>([
    'PLANNING',
    'EDITING',
    'REVIEW',
    'UPLOADED',
    'CANCELLED'
]);
const REVENUE_TYPE_ORDER = [
    'YOUTUBE_PLATFORM',
    'SPONSORSHIP',
    'AFFILIATE',
    'MERCHANDISE',
    'MEMBERSHIP',
    'OTHER'
] as const;
const KST_DATE_FORMATTER = new Intl.DateTimeFormat('en-CA', {
    timeZone: 'Asia/Seoul',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit'
});

let mockScenario: AnalyticsMockScenario = 'SUCCESS';

/** 분석 화면의 정상·서버 오류 상태를 저장소 데이터 변경 없이 전환합니다. */
export function setAnalyticsMockScenario(scenario: AnalyticsMockScenario) {
    mockScenario = scenario;
}

/** 실제 조회처럼 비동기 로딩 상태가 나타나도록 짧은 Mock 지연을 적용합니다. */
async function waitForMockResponse() {
    await new Promise(resolve => setTimeout(resolve, 220));
}

/** 공통 실패 Envelope를 만들어 권한·필터·대상 오류 코드를 보존합니다. */
function fail(errorCode: string, message: string): ApiFailureResponse {
    return {
        success: false,
        errorCode,
        message,
        errors: null
    };
}

/** Analytics가 요구하는 활성 Workspace OWNER·ADMIN 권한을 오류 종류와 함께 확인합니다. */
function analyticsPermissionFailure(
    workspaceId: number,
    userId: number
): ApiFailureResponse | null {
    const member = findActiveWorkspaceMemberByUserId(workspaceId, userId);
    if (!member) {
        return fail(
            'FORBIDDEN_WORKSPACE_ACCESS',
            '현재 제작팀에 접근할 권한이 없습니다.'
        );
    }

    if (member.workspaceRole !== 'OWNER' && member.workspaceRole !== 'ADMIN') {
        return fail(
            'FORBIDDEN_FINANCE_ACCESS',
            '현재 제작팀의 재무 분석을 조회할 권한이 없습니다.'
        );
    }

    return null;
}

/** 실제 존재하는 YYYY-MM-DD 달력 날짜만 기간 필터로 허용합니다. */
function isIsoDate(value: unknown): value is string {
    if (typeof value !== 'string'
        || !/^\d{4}-\d{2}-\d{2}$/.test(value)
        || value.startsWith('0000')) {
        return false;
    }

    const parsed = new Date(`${value}T00:00:00Z`);
    return Number.isFinite(parsed.getTime())
        && parsed.toISOString().slice(0, 10) === value;
}

/** Query의 선택 ID가 서버에서 받을 수 있는 양의 안전 정수인지 확인합니다. */
function isOptionalId(value: unknown): value is number | undefined {
    return value === undefined
        || (Number.isSafeInteger(value) && (value as number) > 0);
}

/** 현재·삭제 Project를 같은 분석 필터와 행 생성 경계에서 사용할 읽기 모델로 변환합니다. */
function toProjectSource(
    project: ProjectDetail | DeletedProjectFinance,
    deleted: boolean
): ProjectSource {
    return {
        projectId: project.projectId,
        workspaceId: project.workspaceId,
        title: project.title,
        channelId: project.channelId,
        channelName: project.channelName,
        projectGroupId: project.projectGroupId,
        status: project.status,
        archivedAt: project.archivedAt,
        videoContents: project.videoContents,
        deleted
    };
}

/** Workspace의 현재 Project와 삭제 당시 스냅샷을 중복 없이 함께 읽습니다. */
function readProjectSources(workspaceId: number): ProjectSource[] {
    return [
        ...readProjects()
            .filter(project => project.workspaceId === workspaceId)
            .map(project => toProjectSource(project, false)),
        ...readDeletedProjectFinance(workspaceId)
            .map(project => toProjectSource(project, true))
    ].sort((left, right) => left.projectId - right.projectId);
}

/** Query 형식과 Workspace 소속 대상 ID를 실제 집계 전에 검증합니다. */
function validateQuery(
    workspaceId: number,
    query: AnalyticsQuery,
    projectSources: readonly ProjectSource[]
): ApiFailureResponse | null {
    if (!query || (query.scopeType !== 'PROJECT' && query.scopeType !== 'PROJECT_GROUP')) {
        return fail('INVALID_FILTER_OPTION', '분석 단위를 다시 확인해 주세요.');
    }

    if ((query.startDate !== undefined && !isIsoDate(query.startDate))
        || (query.endDate !== undefined && !isIsoDate(query.endDate))
        || (query.startDate !== undefined
            && query.endDate !== undefined
            && query.startDate > query.endDate)) {
        return fail('INVALID_DATE_RANGE', '재무 조회 기간을 다시 확인해 주세요.');
    }

    if (!isOptionalId(query.channelId)
        || !isOptionalId(query.projectGroupId)
        || !isOptionalId(query.projectId)
        || (query.projectStatus !== undefined
            && !PROJECT_STATUSES.has(query.projectStatus))) {
        return fail('INVALID_FILTER_OPTION', '분석 필터를 다시 확인해 주세요.');
    }

    if (query.channelId !== undefined
        && !readWorkspaceChannels(workspaceId).some(
            channel => channel.channelId === query.channelId
        )) {
        return fail(
            'CHANNEL_NOT_FOUND',
            '현재 제작팀에서 채널을 찾을 수 없습니다.'
        );
    }

    if (query.projectGroupId !== undefined
        && !readProjectGroups().some(group => (
            group.workspaceId === workspaceId
            && group.projectGroupId === query.projectGroupId
        ))) {
        return fail(
            'PROJECT_GROUP_NOT_FOUND',
            '현재 제작팀에서 프로젝트 그룹을 찾을 수 없습니다.'
        );
    }

    if (query.projectId !== undefined
        && !projectSources.some(project => project.projectId === query.projectId)) {
        return fail(
            'PROJECT_NOT_FOUND',
            '현재 제작팀에서 프로젝트를 찾을 수 없습니다.'
        );
    }

    return null;
}

/** 비용·수익 합계에서 손익, ROI와 수익/비용 배수를 한 번에 파생합니다. */
function createFinancial(
    actualCost: string,
    actualRevenue: string
): AnalyticsFinancial {
    const profit = subtractMoney(actualRevenue, actualCost);
    return {
        actualCost,
        actualRevenue,
        profit,
        roi: calculateRoi(profit, actualCost),
        revenueCostRatio: calculateRevenueCostRatio(
            actualRevenue,
            actualCost
        )
    };
}

/** 여러 비교 행의 비용과 수익만 더한 뒤 파생 비율을 합계 기준으로 다시 계산합니다. */
function sumFinancial(
    financials: readonly AnalyticsFinancial[]
): AnalyticsFinancial {
    return createFinancial(
        sumMoney(financials.map(financial => financial.actualCost)),
        sumMoney(financials.map(financial => financial.actualRevenue))
    );
}

/** 완료 시각을 서버 분석 기준인 Asia/Seoul 달력 날짜로 변환합니다. */
function toKstDate(value: string): string | null {
    const date = new Date(value);
    if (!Number.isFinite(date.getTime())) {
        return null;
    }

    const parts = new Map(
        KST_DATE_FORMATTER.formatToParts(date)
            .map(part => [part.type, part.value])
    );
    const year = parts.get('year');
    const month = parts.get('month');
    const day = parts.get('day');
    return year && month && day ? `${year}-${month}-${day}` : null;
}

/** 날짜가 생략 가능한 양끝 포함 기간 안에 있는지 비교합니다. */
function isInPeriod(date: string, query: AnalyticsQuery): boolean {
    return (!query.startDate || date >= query.startDate)
        && (!query.endDate || date <= query.endDate);
}

/** 선택 기간의 완료 Task와 Project 직접 ACTIVE 항목으로 Project 재무를 계산합니다. */
function calculateProjectFinancial(
    source: ProjectSource,
    query: AnalyticsQuery,
    snapshot: AnalyticsStoreSnapshot
): {
    financial: AnalyticsFinancial;
    revenueEntries: StoredFinancialEntry[];
} {
    const taskAmounts = snapshot.tasks
        .filter(task => (
            task.projectId === source.projectId
            && task.status === 'COMPLETED'
            && task.deletedAt === null
            && task.completedAt !== null
        ))
        .filter(task => {
            const completedOn = task.completedAt
                ? toKstDate(task.completedAt)
                : null;
            return completedOn !== null && isInPeriod(completedOn, query);
        })
        .map(task => task.workerAmount);
    const directEntries = snapshot.entries.filter(entry => (
        entry.scopeType === 'PROJECT'
        && entry.projectId === source.projectId
        && entry.status === 'ACTIVE'
        && isInPeriod(entry.occurredOn, query)
    ));
    const expenseEntries = directEntries.filter(entry => entry.kind === 'EXPENSE');
    const revenueEntries = directEntries.filter(entry => entry.kind === 'REVENUE');
    const actualCost = sumMoney([
        ...taskAmounts,
        ...expenseEntries.map(entry => entry.amount)
    ]);
    const actualRevenue = sumMoney(revenueEntries.map(entry => entry.amount));

    return {
        financial: createFinancial(actualCost, actualRevenue),
        revenueEntries
    };
}

/** 현재 집계는 CURRENT, 누적 집계는 종료 사유 정책까지 적용한 게시물만 선택합니다. */
function isPublicationIncluded(
    publication: YouTubePublication,
    mode: 'current' | 'cumulative'
): boolean {
    if (mode === 'current') {
        return publication.lifecycleStatus === 'CURRENT';
    }

    return publication.lifecycleStatus !== 'REMOVED'
        || publication.removalReason === 'UNAVAILABLE';
}

/** 단일 게시물의 마지막 성공 조회수와 적용 단가로 예상 플랫폼 수익을 소수 6자리로 계산합니다. */
function calculateEstimatedPlatformRevenue(
    publication: YouTubePublication
): string {
    const viewCount = publication.performance?.viewCount ?? 0;
    return multiplyIntegerByDecimal(
        viewCount,
        publication.appliedRate,
        6
    );
}

/** 대표 콘텐츠 게시물을 현재·누적 규칙으로 다시 합산해 최신 저장 상태를 반영합니다. */
function aggregatePublications(
    contents: readonly VideoContent[],
    mode: 'current' | 'cumulative'
): AnalyticsPerformanceAggregate {
    const publications = contents.flatMap(content => (
        content.publications.filter(publication => (
            isPublicationIncluded(publication, mode)
        ))
    ));
    const included = publications.filter(publication => (
        publication.performance?.lastSuccessAt
    ));
    const missingPublicationCount = publications.length - included.length;
    if (included.length === 0) {
        return {
            viewCount: null,
            likeCount: null,
            commentCount: null,
            estimatedPlatformRevenue: null,
            completeness: 'UNAVAILABLE',
            includedPublicationCount: 0,
            missingPublicationCount
        };
    }

    return {
        viewCount: included.reduce(
            (total, publication) => total + (publication.performance?.viewCount ?? 0),
            0
        ),
        likeCount: included.reduce(
            (total, publication) => total + (publication.performance?.likeCount ?? 0),
            0
        ),
        commentCount: included.reduce(
            (total, publication) => total + (publication.performance?.commentCount ?? 0),
            0
        ),
        estimatedPlatformRevenue: sumDecimal(
            included.map(calculateEstimatedPlatformRevenue),
            6
        ),
        completeness: missingPublicationCount > 0 ? 'PARTIAL' : 'COMPLETE',
        includedPublicationCount: included.length,
        missingPublicationCount
    };
}

/** 포함된 대표 콘텐츠의 게시물별 최신 동기화 상태를 분석 응답 행으로 변환합니다. */
function toPublicationSync(
    projectId: number,
    content: VideoContent,
    publication: YouTubePublication,
    channelNames: ReadonlyMap<number, string>
): AnalyticsPublicationSync {
    return {
        publicationId: publication.publicationId,
        projectId,
        videoContentId: content.videoContentId,
        youtubeVideoId: publication.youtubeVideoId,
        contentTitle: content.title,
        channelName: channelNames.get(publication.channelId)
            ?? publication.channelName,
        lifecycleStatus: publication.lifecycleStatus,
        syncStatus: publication.performance?.syncStatus ?? null,
        lastSuccessAt: publication.performance?.lastSuccessAt ?? null,
        lastAttemptedAt: publication.performance?.lastAttemptedAt ?? null,
        lastErrorMessage: publication.performance?.lastErrorMessage ?? null
    };
}

/** 삭제되지 않은 대표 Project의 현재·누적 성과와 게시물 상태를 함께 계산합니다. */
function calculateProjectContent(
    source: ProjectSource,
    channelNames: ReadonlyMap<number, string>
): {
    contentMetrics: AnalyticsContentMetrics | null;
    publicationSync: AnalyticsPublicationSync[];
} {
    if (source.deleted) {
        return {
            contentMetrics: null,
            publicationSync: []
        };
    }

    const contents = source.videoContents.filter(
        content => content.primaryProjectId === source.projectId
    );
    const publicationSync = contents
        .flatMap(content => content.publications
            .filter(publication => isPublicationIncluded(publication, 'cumulative'))
            .map(publication => toPublicationSync(
                source.projectId,
                content,
                publication,
                channelNames
            )))
        .sort((left, right) => left.publicationId - right.publicationId);

    return {
        contentMetrics: {
            current: aggregatePublications(contents, 'current'),
            cumulative: aggregatePublications(contents, 'cumulative')
        },
        publicationSync
    };
}

/** Project별 콘텐츠 성과를 상위 ProjectGroup 또는 전체 요약으로 결합합니다. */
function sumPerformanceAggregates(
    aggregates: readonly AnalyticsPerformanceAggregate[]
): AnalyticsPerformanceAggregate {
    const includedPublicationCount = aggregates.reduce(
        (total, aggregate) => total + aggregate.includedPublicationCount,
        0
    );
    const missingPublicationCount = aggregates.reduce(
        (total, aggregate) => total + aggregate.missingPublicationCount,
        0
    );
    if (includedPublicationCount === 0) {
        return {
            viewCount: null,
            likeCount: null,
            commentCount: null,
            estimatedPlatformRevenue: null,
            completeness: 'UNAVAILABLE',
            includedPublicationCount: 0,
            missingPublicationCount
        };
    }

    return {
        viewCount: aggregates.reduce(
            (total, aggregate) => total + (aggregate.viewCount ?? 0),
            0
        ),
        likeCount: aggregates.reduce(
            (total, aggregate) => total + (aggregate.likeCount ?? 0),
            0
        ),
        commentCount: aggregates.reduce(
            (total, aggregate) => total + (aggregate.commentCount ?? 0),
            0
        ),
        estimatedPlatformRevenue: sumDecimal(
            aggregates.flatMap(aggregate => (
                aggregate.estimatedPlatformRevenue === null
                    ? []
                    : [aggregate.estimatedPlatformRevenue]
            )),
            6
        ),
        completeness: missingPublicationCount > 0 ? 'PARTIAL' : 'COMPLETE',
        includedPublicationCount,
        missingPublicationCount
    };
}

/** 여러 Project의 현재·누적 집계를 동일한 포함·미집계 규칙으로 합산합니다. */
function sumContentMetrics(
    metrics: readonly AnalyticsContentMetrics[]
): AnalyticsContentMetrics {
    return {
        current: sumPerformanceAggregates(metrics.map(item => item.current)),
        cumulative: sumPerformanceAggregates(metrics.map(item => item.cumulative))
    };
}

/** Project 필터는 기간과 독립적으로 현재값 또는 삭제 당시값에 AND로 적용합니다. */
function matchesProjectFilters(
    project: ProjectSource,
    query: AnalyticsQuery
): boolean {
    return (query.channelId === undefined || project.channelId === query.channelId)
        && (query.projectGroupId === undefined
            || project.projectGroupId === query.projectGroupId)
        && (query.projectId === undefined || project.projectId === query.projectId)
        && (query.projectStatus === undefined
            || project.status === query.projectStatus);
}

/** Project의 재무·콘텐츠·동기화 상태를 비교 행과 상위 집계용 기여값으로 계산합니다. */
function calculateProject(
    source: ProjectSource,
    query: AnalyticsQuery,
    snapshot: AnalyticsStoreSnapshot
): ProjectCalculation {
    const financial = calculateProjectFinancial(source, query, snapshot);
    const content = calculateProjectContent(source, snapshot.channelNames);
    return {
        source,
        row: {
            projectId: source.projectId,
            title: source.title,
            channelId: source.channelId,
            // 현재 Project는 최신 표시명을 사용하고 삭제 이력은 삭제 당시 표시명을 유지합니다.
            channelName: source.deleted
                ? source.channelName
                : snapshot.channelNames.get(source.channelId) ?? source.channelName,
            projectGroupId: source.projectGroupId,
            status: source.status,
            archived: source.archivedAt !== null,
            deleted: source.deleted,
            financial: financial.financial,
            contentMetrics: content.contentMetrics
        },
        revenueEntries: financial.revenueEntries,
        publicationSync: content.publicationSync
    };
}

/** ProjectGroup 직접 ACTIVE 항목을 기간으로 제한하고 Channel 필터 포함 규칙을 표시합니다. */
function calculateGroupDirectFinancial(
    projectGroupId: number,
    query: AnalyticsQuery,
    snapshot: AnalyticsStoreSnapshot
): {
    directFinancial: AnalyticsGroupDirectFinancial;
    revenueEntries: StoredFinancialEntry[];
} {
    const entries = snapshot.entries.filter(entry => (
        entry.scopeType === 'PROJECT_GROUP'
        && entry.projectGroupId === projectGroupId
        && entry.status === 'ACTIVE'
        && isInPeriod(entry.occurredOn, query)
    ));
    const expenseEntries = entries.filter(entry => entry.kind === 'EXPENSE');
    const revenueEntries = entries.filter(entry => entry.kind === 'REVENUE');
    const includedInTotals = query.channelId === undefined;
    return {
        directFinancial: {
            actualCost: sumMoney(expenseEntries.map(entry => entry.amount)),
            actualRevenue: sumMoney(revenueEntries.map(entry => entry.amount)),
            includedInTotals
        },
        revenueEntries: includedInTotals ? revenueEntries : []
    };
}

/** 합계에 실제 포함된 ACTIVE Revenue만 유형별로 묶어 안정적인 순서로 반환합니다. */
function calculateRevenueByType(
    entries: readonly StoredFinancialEntry[]
): AnalyticsRevenueTotal[] {
    const amounts = new Map<string, string[]>();
    for (const entry of entries) {
        amounts.set(entry.entryType, [
            ...(amounts.get(entry.entryType) ?? []),
            entry.amount
        ]);
    }

    const typeOrder = new Map<string, number>(
        REVENUE_TYPE_ORDER.map((type, index) => [type, index])
    );
    return [...amounts.entries()]
        .sort(([left], [right]) => (
            (typeOrder.get(left) ?? Number.MAX_SAFE_INTEGER)
            - (typeOrder.get(right) ?? Number.MAX_SAFE_INTEGER)
            || left.localeCompare(right)
        ))
        .map(([revenueType, values]) => ({
            revenueType,
            amount: sumMoney(values)
        }));
}

/** Project 비교 단위의 행·상단 합계·게시물 상태를 구성합니다. */
function createProjectAnalytics(
    query: AnalyticsQuery,
    calculations: readonly ProjectCalculation[]
): AnalyticsData {
    const projects = calculations.map(calculation => calculation.row);
    return {
        scopeType: query.scopeType,
        financial: sumFinancial(projects.map(project => project.financial)),
        revenueByType: calculateRevenueByType(
            calculations.flatMap(calculation => calculation.revenueEntries)
        ),
        contentMetrics: sumContentMetrics(
            projects.flatMap(project => (
                project.contentMetrics ? [project.contentMetrics] : []
            ))
        ),
        projects,
        projectGroups: [],
        publicationSync: calculations
            .flatMap(calculation => calculation.publicationSync)
            .sort((left, right) => left.publicationId - right.publicationId)
    };
}

/** ProjectGroup 비교 단위에서 반환 그룹, 소속 Project와 직접 금액 포함 규칙을 함께 구성합니다. */
function createProjectGroupAnalytics(
    workspaceId: number,
    query: AnalyticsQuery,
    calculations: readonly ProjectCalculation[],
    snapshot: AnalyticsStoreSnapshot
): AnalyticsData {
    const workspaceGroups = readProjectGroups()
        .filter(group => group.workspaceId === workspaceId)
        .filter(group => query.projectGroupId === undefined
            || group.projectGroupId === query.projectGroupId)
        .sort((left, right) => left.projectGroupId - right.projectGroupId);
    const hasProjectSelector = query.channelId !== undefined
        || query.projectId !== undefined
        || query.projectStatus !== undefined;
    const groups = workspaceGroups.filter(group => (
        query.projectGroupId !== undefined
        || !hasProjectSelector
        || calculations.some(calculation => (
            calculation.source.projectGroupId === group.projectGroupId
        ))
    ));
    const returnedGroupIds = new Set(
        groups.map(group => group.projectGroupId)
    );
    const returnedProjects = calculations.filter(calculation => (
        calculation.source.projectGroupId !== null
        && returnedGroupIds.has(calculation.source.projectGroupId)
    ));
    const groupRevenueEntries: StoredFinancialEntry[] = [];
    const projectGroups = groups.map(group => {
        const projectCalculations = returnedProjects.filter(calculation => (
            calculation.source.projectGroupId === group.projectGroupId
        ));
        const direct = calculateGroupDirectFinancial(
            group.projectGroupId,
            query,
            snapshot
        );
        const projectFinancial = projectCalculations.map(
            calculation => calculation.row.financial
        );
        const financial = sumFinancial([
            ...projectFinancial,
            ...(direct.directFinancial.includedInTotals
                ? [createFinancial(
                    direct.directFinancial.actualCost,
                    direct.directFinancial.actualRevenue
                )]
                : [])
        ]);
        groupRevenueEntries.push(
            ...projectCalculations.flatMap(
                calculation => calculation.revenueEntries
            ),
            ...direct.revenueEntries
        );

        return {
            projectGroupId: group.projectGroupId,
            name: group.name,
            status: group.status,
            financial,
            contentMetrics: sumContentMetrics(
                projectCalculations.flatMap(calculation => (
                    calculation.row.contentMetrics
                        ? [calculation.row.contentMetrics]
                        : []
                ))
            ),
            directFinancial: direct.directFinancial
        };
    });

    return {
        scopeType: query.scopeType,
        financial: sumFinancial(
            projectGroups.map(group => group.financial)
        ),
        revenueByType: calculateRevenueByType(groupRevenueEntries),
        contentMetrics: sumContentMetrics(
            projectGroups.map(group => group.contentMetrics)
        ),
        projects: returnedProjects.map(calculation => calculation.row),
        projectGroups,
        publicationSync: returnedProjects
            .flatMap(calculation => calculation.publicationSync)
            .sort((left, right) => left.publicationId - right.publicationId)
    };
}

/** Workspace Analytics 필터 옵션을 동일한 OWNER·ADMIN 권한 경계에서 조회합니다. */
export async function listAnalyticsTargets(
    workspaceId: number,
    userId: number
): Promise<ApiResponse<AnalyticsTargets>> {
    await waitForMockResponse();
    const permissionFailure = analyticsPermissionFailure(workspaceId, userId);
    if (permissionFailure) {
        return permissionFailure;
    }

    if (mockScenario === 'SERVER_ERROR') {
        return fail(
            'INTERNAL_SERVER_ERROR',
            '분석 필터 대상을 불러오지 못했습니다.'
        );
    }

    const projects = readProjectSources(workspaceId);
    return {
        success: true,
        data: {
            channels: readWorkspaceChannels(workspaceId)
                .sort((left, right) => left.channelId - right.channelId)
                .map(channel => ({
                    channelId: channel.channelId,
                    name: channel.name
                })),
            projectGroups: readProjectGroups()
                .filter(group => group.workspaceId === workspaceId)
                .sort((left, right) => left.projectGroupId - right.projectGroupId)
                .map(group => ({
                    projectGroupId: group.projectGroupId,
                    name: group.name
                })),
            projects: projects.map(project => ({
                projectId: project.projectId,
                title: project.title,
                channelId: project.channelId,
                projectGroupId: project.projectGroupId,
                status: project.status,
                deleted: project.deleted,
                archived: project.archivedAt !== null
            }))
        }
    };
}

/** 확정된 SCR-12 필터·재무·콘텐츠 계약으로 Workspace 분석 결과를 계산합니다. */
export async function getWorkspaceAnalytics(
    workspaceId: number,
    userId: number,
    query: AnalyticsQuery
): Promise<ApiResponse<AnalyticsData>> {
    await waitForMockResponse();
    const permissionFailure = analyticsPermissionFailure(workspaceId, userId);
    if (permissionFailure) {
        return permissionFailure;
    }

    if (mockScenario === 'SERVER_ERROR') {
        return fail(
            'INTERNAL_SERVER_ERROR',
            '분석 결과를 불러오지 못했습니다.'
        );
    }

    const projectSources = readProjectSources(workspaceId);
    const validationFailure = validateQuery(
        workspaceId,
        query,
        projectSources
    );
    if (validationFailure) {
        return validationFailure;
    }

    const snapshot: AnalyticsStoreSnapshot = {
        entries: readFinancialEntries(workspaceId),
        tasks: readStoredProjectTasks(workspaceId),
        channelNames: new Map(
            readWorkspaceChannels(workspaceId)
                .map(channel => [channel.channelId, channel.name])
        )
    };
    const calculations = projectSources
        .filter(project => matchesProjectFilters(project, query))
        .map(project => calculateProject(project, query, snapshot));

    return {
        success: true,
        data: query.scopeType === 'PROJECT'
            ? createProjectAnalytics(query, calculations)
            : createProjectGroupAnalytics(
                workspaceId,
                query,
                calculations,
                snapshot
            )
    };
}
