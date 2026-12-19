import type { PrimaryProjectChangeReasonType, ProjectVideoType, VideoContentProjectCandidate,
    YouTubePublicationResponse, YouTubeRemovalReason } from '../../types/project';
import { send } from './request';

type Content = { title: string; videoType: ProjectVideoType };
type Upload = { channelId: number; publishedAt: string | null; youtubeVideo: string };
type Version = { expectedVersion: number };
type Replacement = { replaceCurrentPublicationId: number | null; replaceCurrentPublicationVersion: number | null };
type Candidates = { items: VideoContentProjectCandidate[]; connectedProjects: VideoContentProjectCandidate[];
    page: number; totalPages: number };

const content = (id: number) => '/video-contents/' + id;
const publication = (id: number) => '/youtube-publications/' + id;

/** 최초 영상은 콘텐츠와 한 요청으로 검증하고 등록한다. 성과 동기화는 별도로 요청한다. */
export const createProjectVideoContent = (projectId: number, body: Content & { initialPublication: Upload | null }) =>
    send<unknown, unknown>('/projects/' + projectId + '/video-contents', 'POST', body);
export const updateVideoContent = (id: number, body: Content & Version) => send(content(id), 'PATCH', body);
export const deleteProjectVideoContent = (id: number, expectedVersion: number) =>
    send(content(id), 'DELETE', { expectedVersion });

/** 연결된 전체 프로젝트와 검색 결과 페이지를 구분한다. */
export const getVideoContentProjectCandidates = (sourceProjectId: number, id: number, keyword = '', page = 1) =>
    send<Candidates>(content(id) + '/project-candidates', 'GET', undefined, { sourceProjectId, keyword, page, size: 10 });
export const changeConnection = (id: number, target: VideoContentProjectCandidate, expectedVersion: number) =>
    send(content(id) + '/projects/' + target.projectId, target.connected ? 'DELETE' : 'POST', { expectedVersion });
export const changeVideoContentPrimaryProject = (id: number, body: Version & { primaryProjectId: number;
    changeReasonType: PrimaryProjectChangeReasonType; changeReason: string | null }) =>
    send(content(id) + '/primary-project', 'PATCH', body);

/** 채널의 현재 게시물을 사용자가 확인한 경우에만 대체 대상과 버전을 함께 전송한다. */
export const createYouTubePublication = (id: number, body: Upload & {
    supersedesPublicationId: number | null; supersedesPublicationVersion: number | null }) =>
    send<unknown, unknown>(content(id) + '/youtube-publications', 'POST', body);
export const updateYouTubePublication = (id: number, body: { channelId?: number; publishedAt?: string | null } & Version & Replacement) =>
    send(publication(id), 'PATCH', body);
export const syncYouTubePublication = (id: number) => send(publication(id) + '/sync', 'POST');

/** 종료 시 사유를, 복원 시에는 교체할 게시물의 버전을 전달한다. */
export function changeLifecycle(id: number, expectedVersion: number, removalReason: YouTubeRemovalReason | null,
    current?: YouTubePublicationResponse) {
    return send(publication(id) + '/lifecycle', 'PATCH', {
        expectedVersion, lifecycleStatus: removalReason ? 'REMOVED' : 'CURRENT', removalReason,
        replaceCurrentPublicationId: current?.publicationId ?? null,
        replaceCurrentPublicationVersion: current?.version ?? null
    });
}
