import type {
    DefaultRateChangeImpactItem, PerformanceAggregate, PrimaryProjectChangeReasonType, ProjectDetail, ProjectVideoType,
    VideoContent, YouTubePublication
} from '../../types/project';
import type { WorkspaceMember } from '../../types/workspaceSettings';
import { findWorkspaceChannel } from '../workspaces/channels';
import { findSyncedProject, readProject, readVideoPrimary, replaceVideoContent, videoIdentity, type ProjectIdentity } from './projectStore';

export const PRIMARY_REASON_TYPES = new Set<PrimaryProjectChangeReasonType>(['MERGED', 'CONNECTION_CORRECTION', 'PERFORMANCE_ATTRIBUTION', 'OTHER']);

/** 소수 문자열을 금액 비교에 사용할 정규형으로 바꿉니다. */
export function comparableRate(value: string): string {
    const [integerPart, fractionPart = ''] = value.split('.');
    const integer = integerPart.replace(/^0+(?=\d)/, '') || '0';
    const fraction = fractionPart.replace(/0+$/, '');
    return fraction ? `${integer}.${fraction}` : integer;
}

/** 현재 또는 누적 기준에 포함되는 게시물의 마지막 성공 성과를 합산합니다. */
export function aggregatePublications(publications: YouTubePublication[], mode: 'current' | 'cumulative'): PerformanceAggregate {
    const targets = publications.filter(publication => {
        if (mode === 'current') return publication.lifecycleStatus === 'CURRENT';
        return publication.lifecycleStatus !== 'REMOVED' || publication.removalReason === 'UNAVAILABLE';
    });
    const measured = targets.filter(publication => publication.performance?.lastSuccessAt);
    const missingPublicationCount = targets.length - measured.length;
    const completeness = targets.length === 0 || measured.length === 0
        ? 'UNAVAILABLE'
        : missingPublicationCount > 0 ? 'PARTIAL' : 'COMPLETE';
    const sums = measured.reduce((total, publication) => {
        const performance = publication.performance;
        if (!performance) return total;
        return {
            viewCount: total.viewCount + performance.viewCount,
            likeCount: total.likeCount + performance.likeCount,
            commentCount: total.commentCount + performance.commentCount,
            estimatedRevenue: total.estimatedRevenue + performance.viewCount * Number(publication.appliedRate)
        };
    }, { viewCount: 0, likeCount: 0, commentCount: 0, estimatedRevenue: 0 });
    return { ...sums, estimatedRevenue: sums.estimatedRevenue.toFixed(2), completeness, includedPublicationCount: measured.length, missingPublicationCount };
}

/** 게시물 변경 뒤 현재·누적 파생 집계를 같은 규칙으로 다시 계산합니다. */
export function recalculateContent(content: VideoContent): VideoContent {
    return { ...content, currentPerformance: aggregatePublications(content.publications, 'current'), cumulativePerformance: aggregatePublications(content.publications, 'cumulative') };
}

/** 영상 유형과 Channel 조합에 맞는 최신 기본 단가를 반환합니다. */
export function defaultRate(workspaceId: number, channelId: number, videoType: ProjectVideoType): string | null {
    const channel = findWorkspaceChannel(workspaceId, channelId);
    if (!channel) return null;
    return videoType === 'LONG' ? channel.longFormRate : channel.shortFormRate;
}

/** VideoContent 영상 유형 변경으로 실제 단가가 달라지는 게시물을 계산합니다. */
export function videoTypeRateImpacts(workspaceId: number, content: VideoContent, videoType: ProjectVideoType): DefaultRateChangeImpactItem[] {
    return content.publications.flatMap(publication => {
        if (publication.revenueOption !== 'DEFAULT') return [];
        const nextRate = defaultRate(workspaceId, publication.channelId, videoType);
        if (nextRate === null || comparableRate(nextRate) === comparableRate(publication.appliedRate)) return [];
        const views = publication.performance?.viewCount ?? 0;
        return [{ publicationId: publication.publicationId, channelId: publication.channelId, channelName: publication.channelName, rateWillChange: true as const, currentRate: publication.appliedRate, nextRate, estimatedRevenueDelta: (views * (Number(nextRate) - Number(publication.appliedRate))).toFixed(2) }];
    });
}

/** 영상 변경은 게시물·단가를 전송하지 않고 각 탭의 원본에서 같은 변경을 계산합니다. */
export type MockVideoUpdate = ReturnType<typeof videoIdentity> & {
    anchor: ProjectIdentity;
    changedAt: string;
} & (
    | { action: 'EDIT'; title: string; videoType: ProjectVideoType }
    | { action: 'PRIMARY'; from: ProjectIdentity; to: ProjectIdentity; reasonType: PrimaryProjectChangeReasonType; reason: string | null }
);

// 연결과 편집이 동시에 확정된 경우 마지막으로 반영한 편집보다 새로운 제목·유형만 병합합니다.
const editVersions = new Map<number, number>();

/** 발행과 검증이 끝난 영상의 변경별 순서와 전체 버전을 함께 반영합니다. */
export function applyVideoUpdate(change: MockVideoUpdate, next: VideoContent, source: 'local' | 'remote') {
    if (change.action === 'EDIT') editVersions.set(change.videoContentId, change.version);
    replaceVideoContent(change.videoContentId, next, source);
}

/** 이미 확인된 제목·유형 변경에 해당하는 DEFAULT 단가만 갱신합니다. */
export function editedVideo(content: VideoContent, title: string, videoType: ProjectVideoType, impacts: DefaultRateChangeImpactItem[]) {
    const impactMap = new Map(impacts.map(impact => [impact.publicationId, impact.nextRate as string]));
    const publications = content.publications.map(publication => {
        const nextRate = impactMap.get(publication.publicationId);
        return nextRate === undefined ? publication : { ...publication, appliedRate: nextRate, version: publication.version + 1 };
    });
    return recalculateContent({ ...content, title, videoType, publications, version: content.version + 1 });
}

/** 다른 탭의 번호는 각 탭의 프로젝트 식별자로 변환한 뒤 대표 변경 이력에 남깁니다. */
export function reassignedVideo(
    content: VideoContent, change: Extract<MockVideoUpdate, { action: 'PRIMARY' }>,
    from: Pick<ProjectDetail, 'projectId' | 'title' | 'projectGroupId' | 'projectGroupName'>, to: ProjectDetail, changedByName: string
): VideoContent {
    return {
        ...content, primaryProjectId: to.projectId, version: change.version,
        primaryProjectHistory: [...content.primaryProjectHistory, {
            fromProjectId: from.projectId, toProjectId: to.projectId, fromProjectName: from.title, toProjectName: to.title,
            fromProjectGroupId: from.projectGroupId, toProjectGroupId: to.projectGroupId,
            fromProjectGroupName: from.projectGroupName, toProjectGroupName: to.projectGroupName,
            changedByName, changedAt: change.changedAt, reasonType: change.reasonType, reason: change.reason
        }]
    };
}

/** 수신 탭도 활성 참여와 그룹 경계를 검증하고 동일 영상의 모든 사본을 함께 변경합니다. */
export function receiveVideoUpdate(
    workspaceId: number, actor: Pick<WorkspaceMember, 'name' | 'workspaceMemberId' | 'workspaceRole'>, change: MockVideoUpdate
) {
    const anchor = change?.anchor && findSyncedProject(workspaceId, change.anchor);
    const content = anchor?.videoContents.find(item => item.videoContentId === change.videoContentId);
    if (!anchor || anchor.archivedAt || !content || videoIdentity(content).videoCreationId !== change.videoCreationId
        || !Number.isSafeInteger(change.version) || change.version < 1) return;
    const manager = actor.workspaceRole !== 'MEMBER';
    const participates = (project: ProjectDetail, edit: boolean) => manager || project.members.some(item =>
        item.active && item.workspaceMemberId === actor.workspaceMemberId && (!edit || item.permission === 'EDIT'));
    if (!participates(anchor, false)) return;
    if (change.action === 'EDIT') {
        if (change.version <= (editVersions.get(content.videoContentId) ?? 0)
            || typeof change.title !== 'string' || !change.title.trim() || change.title.length > 150
            || !['LONG', 'SHORTS'].includes(change.videoType)) return;
        if (!manager && !content.connectedProjectIds.some(id => {
            const project = readProject(workspaceId, id);
            return project && !project.archivedAt && participates(project, true);
        })) return;
        const impacts = content.videoType === change.videoType ? [] : videoTypeRateImpacts(workspaceId, content, change.videoType);
        const next = editedVideo(content, change.title, change.videoType, impacts);
        applyVideoUpdate(change, { ...next, version: Math.max(next.version, change.version) }, 'remote');
        return true;
    } else if (change.action === 'PRIMARY' && change.from && change.to) {
        const previous = readVideoPrimary(workspaceId, content, change.from);
        const to = findSyncedProject(workspaceId, change.to);
        if (!previous || !to || to.archivedAt || (!previous.deleted && previous.project.archivedAt)
            || content.primaryProjectId === to.projectId || change.version !== content.version + 1
            || !content.connectedProjectIds.includes(to.projectId) || !PRIMARY_REASON_TYPES.has(change.reasonType)
            || (change.reason !== null && (typeof change.reason !== 'string' || change.reason.length > 255))
            || (!manager && (previous.deleted || previous.project.projectGroupId !== to.projectGroupId
                || !participates(previous.project, true) || !participates(to, true)))) return;
        applyVideoUpdate(change, reassignedVideo(content, change, previous.project, to, actor.name), 'remote');
        return true;
    }
}
