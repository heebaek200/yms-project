import { PublicationTimeline } from './PublicationTimeline';
import { deleteViewedProject } from '../navigation/projectDeletion';
import ProjectAccessCheck from '../components/common/ProjectAccessCheck';
import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { Link, useBlocker, useLocation, useNavigate, useParams, useSearchParams } from 'react-router';
import { getWorkspaceChannels } from '../api/rest/workspace';
import { isRetryableReadError, toApiFailureResponse } from '../api/errors';
import type { ApiFailureResponse } from '../api/types';
import { createWorkspaceProject, getProjectGroupOptions, getWorkspaceProject, getWorkspaceProjects, setWorkspaceProjectArchived, updateWorkspaceProject, updateWorkspaceProjectStatus, type SaveProjectRequest } from '../api/rest/projects';
import {
    changeVideoContentPrimaryProject,
    changeConnection,
    createProjectVideoContent,
    createYouTubePublication,
    deleteProjectVideoContent,
    getVideoContentProjectCandidates,
    changeLifecycle,
    syncYouTubePublication,
    updateVideoContent,
    updateYouTubePublication,
} from '../api/rest/youtube';
import CompositionSafeSearchInput from '../components/common/CompositionSafeSearchInput';
import FeedbackMessage, { type FeedbackMessageType } from '../components/common/FeedbackMessage';
import FilterCard from '../components/common/FilterCard';
import ResourceNavigationLink from '../components/common/ResourceNavigationLink';
import ProjectAreaTabs from '../components/project-groups/ProjectAreaTabs';
import ModalDialog from '../components/common/ModalDialog';
import { localPublicationTime, publicationChanges, publicationChannelId } from '../components/projects/publicationForm';
import ProjectDetailHeader from '../components/projects/ProjectDetailHeader';
import { useAuth } from '../contexts/AuthContext';
import { useWorkspace } from '../hooks/useWorkspace';
import { createProjectFormGuard } from '../navigation/projectFormGuard';
import { projectListDestination, projectListGroupCorrection, projectListPageCorrection, projectListScrollTop, readProjectListState, rememberProjectListPosition } from '../navigation/projectListHistory';
import { navigateAfterConfirmation, registerUnsavedChangesGuard } from '../navigation/unsavedChangesGuard';
import { PUBLICATION_STATUS_LABEL } from '../types/project';
import type { DuplicateYouTubeVideoLocation, PrimaryProjectChangeReasonType, ProjectAccessRole, ProjectDetailResponse, ProjectListItemResponse, ProjectVideoType, VideoContentProjectCandidate, VideoContentResponse, YouTubePublicationResponse, YouTubeRemovalReason } from '../types/project';
import type { ProjectStatus } from '../types/projectGroup';
import type { WorkspaceChannelListItem } from '../types/workspaceSettings';
import { PROJECT_STATUS_LABELS } from '../projectStatuses';
import { analyticsPath } from '../routes/analyticsQuery';
import './ProjectGroupPage.css';
import './ProjectsPage.css';
import '../components/common/ResourceNavigationLink.css';

type FormValues = { title: string; content: string; channelId: string; projectGroupId: string; videoType: '' | ProjectVideoType; status: ProjectStatus; dueDate: string; plannedUploadDate: string };
type Feedback = { type: FeedbackMessageType; message: string };
type Errors = Partial<Record<keyof FormValues | 'form', string>>;
type ContentFormField = 'title' | 'youtubeVideo' | 'channelId' | 'publishedAt';
type YouTubeFormErrors = { fieldErrors: Partial<Record<ContentFormField, string>>; error: string | null };

/** 현재 모달에서 수정할 수 있는 오류는 해당 입력 아래에, 나머지는 폼 하단에 표시합니다. */
function youtubeFormErrors(response: ApiFailureResponse<unknown>, fields: ContentFormField[]): YouTubeFormErrors {
    const fieldErrors = Object.fromEntries(
        (response.errors ?? []).filter(error => fields.includes(error.field as ContentFormField)).map(error => [error.field, error.reason])
    );
    if (Object.keys(fieldErrors).length > 0) {
        window.requestAnimationFrame(() => document.querySelector<HTMLElement>('#youtube-management-modal-title')?.closest('[role="dialog"]')?.querySelector<HTMLElement>('[aria-invalid="true"]')?.focus());
        return { fieldErrors, error: null };
    }
    return { fieldErrors, error: response.message };
}

type YouTubeModalState =
    | { kind: 'CONTENT_FORM'; content: VideoContentResponse | null; title: string; videoType: ProjectVideoType; youtubeVideo: string; channelId: string; publishedAt: string; duplicateLocation: DuplicateYouTubeVideoLocation | null } & YouTubeFormErrors
    | { kind: 'PUBLICATION_FORM'; content: VideoContentResponse; publication: YouTubePublicationResponse | null; youtubeVideo: string; channelId: string; publishedAt: string; duplicateLocation: DuplicateYouTubeVideoLocation | null } & YouTubeFormErrors
    | { kind: 'CONNECTIONS'; content: VideoContentResponse; connectedProjects: VideoContentProjectCandidate[]; candidates: VideoContentProjectCandidate[]; keyword: string; appliedKeyword: string; page: number; totalPages: number; requestId: number; readOnly: boolean; loading: boolean; error: string | null }
    | { kind: 'PRIMARY_FORM'; content: Pick<VideoContentResponse, 'videoContentId' | 'version'>; candidates: VideoContentProjectCandidate[]; projectId: string; reasonType: PrimaryProjectChangeReasonType; reason: string; error: string | null }
    | { kind: 'CONTENT_DELETE'; content: VideoContentResponse; error: string | null }
    | { kind: 'CONTENT_HISTORY'; content: VideoContentResponse }
    | { kind: 'PUBLICATION_HISTORY'; publication: YouTubePublicationResponse };


const STATUS_LABEL = PROJECT_STATUS_LABELS;
const EMPTY_FORM: FormValues = { title: '', content: '', channelId: '', projectGroupId: '', videoType: '', status: 'PLANNING', dueDate: '', plannedUploadDate: '' };

/** 다른 사용자가 현재 게시물을 먼저 교체한 경우도 최신 대상부터 다시 확인한다. */
function isVideoConflict(code: string) {
    return code.endsWith('_VERSION_CONFLICT') || ['CURRENT_PUBLICATION_EXISTS', 'INVALID_PUBLICATION_REPLACEMENT',
        'PUBLICATION_ALREADY_CURRENT', 'PUBLICATION_NOT_CURRENT'].includes(code);
}

/** 오류 응답의 data가 중복 YouTube 동영상 위치 계약인지 판별합니다. */
function isDuplicateYouTubeVideoLocation(value: unknown): value is DuplicateYouTubeVideoLocation {
    return typeof value === 'object' && value !== null && 'canAccess' in value;
}

/** 새 프로젝트에서 선택 가능한 채널이 하나뿐이면 해당 채널을 초기값으로 사용합니다. */
function createProjectForm(channels: WorkspaceChannelListItem[]): FormValues {
    return {
        ...EMPTY_FORM,
        channelId: channels.length === 1 ? String(channels[0].channelId) : ''
    };
}

/** API 상세를 모달 입력 상태로 변환합니다. */
function toForm(project: ProjectDetailResponse): FormValues {
    return { title: project.title, content: project.content ?? '', channelId: String(project.channelId), projectGroupId: project.projectGroupId ? String(project.projectGroupId) : '', videoType: project.videoType, status: project.status, dueDate: project.dueDate ?? '', plannedUploadDate: project.plannedUploadDate ?? '' };
}

/** 보관 해제는 항상 허용하고 새 보관은 완료·취소 상태로 제한합니다. */
function isArchiveActionAvailable(project: ProjectDetailResponse): boolean {
    return project.archivedAt !== null
        || project.status === 'UPLOADED'
        || project.status === 'CANCELLED';
}

/** URL 필터 목록과 권한별 프로젝트 상세·수정 기능을 제공합니다. */
function ProjectsPage() {
    const { projectId: rawId } = useParams();
    const projectId = rawId ? Number(rawId) : null;
    const [params, setParams] = useSearchParams();
    const location = useLocation();
    const navigate = useNavigate();
    const { user } = useAuth();
    const { currentWorkspace } = useWorkspace();
    const [projectList, setProjectList] = useState<{
        items: ProjectListItemResponse[];
        totalPages: number;
        scrollTop?: number;
        correction?: { requestKey: string; search: string };
    } | null>(null);
    const [detail, setDetail] = useState<ProjectDetailResponse | null>(null);
    const [channelList, setChannelList] = useState<{
        workspaceId: number;
        items: WorkspaceChannelListItem[];
        error?: ApiFailureResponse;
    }>();
    const [loading, setLoading] = useState(true);
    const [error, setError] = useState<{ message: string; retryable?: boolean } | null>(null);
    const [feedback, setFeedback] = useState<Feedback | null>(null);
    const [modalOpen, setModalOpen] = useState(false);
    const [editingProject, setEditingProject] = useState<ProjectDetailResponse | null>(null);
    const [form, setForm] = useState<FormValues>(EMPTY_FORM);
    const [initialForm, setInitialForm] = useState<FormValues>(EMPTY_FORM);
    const [errors, setErrors] = useState<Errors>({});
    const [submitting, setSubmitting] = useState(false);
    const [youtubeModal, setYoutubeModal] = useState<YouTubeModalState | null>(null);
    const [youtubeSubmitting, setYoutubeSubmitting] = useState(false);
    const allowNavigation = useRef(false);
    const formRef = useRef<HTMLFormElement>(null);
    const latestReadRequestIdRef = useRef(0);
    const latestChannelRequestIdRef = useRef(0);
    const latestConnectionRequestIdRef = useRef(0);
    const activeViewContextRef = useRef('');
    const activeWorkspaceIdRef = useRef<number | null>(null);
    const isAdmin = currentWorkspace?.myRole === 'OWNER' || currentWorkspace?.myRole === 'ADMIN';
    const context = useMemo(() => ({ userId: user?.userId ?? 0, userName: user?.name ?? '', workspaceRole: currentWorkspace?.myRole ?? 'MEMBER' as const }), [currentWorkspace?.myRole, user]);
    // 새 제작팀의 응답을 기다리는 동안 이전 팀의 채널을 필터나 생성 폼에서 선택할 수 없게 합니다.
    const currentChannels = channelList?.workspaceId === currentWorkspace?.workspaceId ? channelList : undefined;
    const channels = useMemo(() => currentChannels?.items ?? [], [currentChannels]);
    const [options, setOptions] = useState<import('../api/rest/projects').GroupOption[]>();
    const groups = options ?? [];
    const groupCorrection = options && currentWorkspace && projectId === null ? projectListGroupCorrection(params, groups) : null;
    const viewContextKey = `${context.userId}:${currentWorkspace?.workspaceId ?? 'none'}:${projectId ?? 'list'}:${params.toString()}:${location.key}`;
    // 다른 필터나 이전 역할의 페이지 수로 새 조회를 보정하지 않습니다.
    const listRequestKey = `${viewContextKey}:${context.workspaceRole}`;
    const listCorrection = groupCorrection ?? (projectList?.correction?.requestKey === listRequestKey
        ? projectList.correction.search : null);
    const dirty = modalOpen && JSON.stringify(form) !== JSON.stringify(initialForm);
    const savingForm = modalOpen && submitting;
    const formGuard = useMemo(() => createProjectFormGuard({ dirty, saving: savingForm }), [dirty, savingForm]);
    const blocker = useBlocker(transition => !allowNavigation.current && !!formGuard?.shouldBlock(transition));

    // 응답 적용 기준을 Paint 전에 갱신해 이전 제작팀·Route 요청이 새 화면을 덮어쓰지 못하게 합니다.
    useLayoutEffect(() => {
        activeViewContextRef.current = viewContextKey;
        activeWorkspaceIdRef.current = currentWorkspace?.workspaceId ?? null;
        return () => {
            activeViewContextRef.current = '';
            activeWorkspaceIdRef.current = null;
        };
    }, [currentWorkspace?.workspaceId, viewContextKey]);


    /** 현재 제작팀의 활성 채널을 필터와 폼에 공급합니다. */
    const loadChannels = useCallback(async () => {
        if (!currentWorkspace) return;
        const workspaceId = currentWorkspace.workspaceId;
        const requestId = ++latestChannelRequestIdRef.current;
        setChannelList(undefined);
        const [response, filter] = await Promise.all([
            getWorkspaceChannels(workspaceId, context.userId, { activeOnly: true }).catch(toApiFailureResponse),
            getProjectGroupOptions(workspaceId)
        ]);
        if (requestId !== latestChannelRequestIdRef.current || activeWorkspaceIdRef.current !== workspaceId) return;
        if (!filter.success) {
            setChannelList({ workspaceId, items: [], error: filter });
            return;
        }
        setOptions(filter.data.projectGroups);
        setChannelList(response.success
            ? { workspaceId, items: response.data }
            : { workspaceId, items: [], error: response });
    }, [currentWorkspace, context.userId]);

    /** query string을 AND 조건으로 전달해 프로젝트 목록을 조회합니다. */
    const loadList = useCallback(async () => {
        if (!currentWorkspace || projectId !== null || groupCorrection !== null) return;
        const requestId = ++latestReadRequestIdRef.current;
        setDetail(null);
        setLoading(true); setError(null);
        const response = await getWorkspaceProjects(currentWorkspace.workspaceId, { view: params.get('view') === 'archived' ? 'archived' : 'active', status: (params.get('status') as ProjectStatus | 'ALL') ?? 'ALL', channelId: Number(params.get('channelId')) || null, projectGroupId: Number(params.get('projectGroupId')) || null, participation: params.get('participation') === 'MINE' ? 'MINE' : 'ALL', keyword: params.get('keyword') ?? '', page: Number(params.get('page')) || 1 }, context).catch(toApiFailureResponse);
        if (requestId !== latestReadRequestIdRef.current || activeViewContextRef.current !== viewContextKey) return;
        if (response.success) {
            const { items, totalPages } = response.data;
            const search = projectListPageCorrection(params, totalPages);
            if (search !== null) {
                // 새 페이지를 받을 때까지 로딩을 유지해 빈 목록과 이전 스크롤 위치를 표시하지 않습니다.
                setProjectList({ items, totalPages, correction: { requestKey: listRequestKey, search } });
                return;
            }
            const scrollTop = projectListScrollTop(location.state, context.userId, currentWorkspace.workspaceId, params);
            setProjectList({ items, totalPages, scrollTop });
        } else setError({ message: response.message, retryable: isRetryableReadError(response.errorCode) });
        setLoading(false);
    }, [context, currentWorkspace, groupCorrection, listRequestKey, location.state, params, projectId, viewContextKey]);

    // 로딩 중에는 문서 높이가 짧으므로 요청한 목록 카드가 렌더링된 직후 한 번만 복원합니다.
    useLayoutEffect(() => {
        if (projectList?.scrollTop !== undefined) window.scrollTo({ top: projectList.scrollTop });
    }, [projectList]);

    /** Route ID와 사용자 권한을 적용해 프로젝트 상세를 조회합니다. */
    const loadDetail = useCallback(async () => {
        if (!currentWorkspace || projectId === null) return;
        const requestId = ++latestReadRequestIdRef.current;
        const requestContextKey = activeViewContextRef.current;
        setLoading(true); setError(null);
        const response = await getWorkspaceProject(currentWorkspace.workspaceId, projectId, context).catch(toApiFailureResponse);
        if (requestId !== latestReadRequestIdRef.current || activeViewContextRef.current !== requestContextKey) return;
        if (response.success) setDetail(response.data); else { setDetail(null); setError({ message: response.message, retryable: isRetryableReadError(response.errorCode) }); }
        setLoading(false);
        return response.success ? response.data : undefined;
    }, [context, currentWorkspace, projectId]);


    useEffect(() => { void loadChannels(); }, [loadChannels]);
    useEffect(() => { if (projectId === null) void loadList(); else if (Number.isInteger(projectId)) void loadDetail(); else { latestReadRequestIdRef.current += 1; setLoading(false); setError({ message: '올바르지 않은 프로젝트 주소입니다.' }); } }, [loadDetail, loadList, projectId]);
    useEffect(() => { setDetail(null); setProjectList(null); setFeedback(null); setModalOpen(false); setEditingProject(null); }, [currentWorkspace?.workspaceId]);
    useEffect(() => { setYoutubeModal(null); }, [currentWorkspace?.workspaceId, projectId]);
    useEffect(() => {
        if (!modalOpen || editingProject || channels.length !== 1) return;
        const channelId = String(channels[0].channelId);

        // 모달을 먼저 연 뒤 채널 조회가 끝난 경우에도 초기값과 변경 기준을 함께 맞춥니다.
        setForm(current => current.channelId ? current : { ...current, channelId });
        setInitialForm(current => current.channelId ? current : { ...current, channelId });
    }, [channels, editingProject, modalOpen]);
    useEffect(() => { allowNavigation.current = false; }, [location.pathname]);
    useEffect(() => {
        // 생성 폼을 떠나지 않는 필터 정리입니다. 저장 중에 URL을 교체하면 원래 요청의 결과가 무시됩니다.
        if (listCorrection === null || savingForm || allowNavigation.current) return;
        navigateAfterConfirmation(() => setParams(listCorrection, { replace: true, state: location.state }));
    }, [listCorrection, location.state, savingForm, setParams]);
    useLayoutEffect(() => {
        if (!formGuard) return;
        const unregister = registerUnsavedChangesGuard(formGuard.confirmDeparture);
        const handler = (event: BeforeUnloadEvent) => event.preventDefault();
        window.addEventListener('beforeunload', handler);
        return () => {
            unregister();
            window.removeEventListener('beforeunload', handler);
        };
    }, [formGuard]);

    useEffect(() => {
        if (blocker.state !== 'blocked') return;
        if (!formGuard?.confirmDeparture()) {
            blocker.reset();
            return;
        }
        setModalOpen(false);
        setEditingProject(null);
        blocker.proceed();
    }, [blocker, formGuard]);

    // 저장 실패로 입력이 다시 활성화된 뒤 오류 위치에서 키보드로 수정을 이어갑니다.
    useLayoutEffect(() => {
        if (savingForm) return;
        const target = formRef.current?.querySelector<HTMLElement>('[aria-invalid="true"], [data-form-error]');
        target?.focus();
        target?.closest('label')?.scrollIntoView({ block: 'nearest' });
    }, [savingForm]);

    /** 단일 필터를 URL에 반영하고 페이지를 초기화합니다. */
    const setFilter = (key: string, value: string) => {
        const next = new URLSearchParams(params);
        if (value) next.set(key, value); else next.delete(key);
        if (key !== 'page') next.delete('page');
        // 검색어 입력은 현재 이력을 교체해 글자마다 브라우저 뒤로 가기 항목이 쌓이지 않게 합니다.
        setParams(next, { replace: key === 'keyword' });
    };

    /** 생성 또는 수정 모달을 확정된 초기 상태로 엽니다. */
    const openForm = useCallback((project?: ProjectDetailResponse) => {
        const values = project ? toForm(project) : createProjectForm(channels);
        setEditingProject(project ?? null); setForm(values); setInitialForm(values); setErrors({}); setFeedback(null); setModalOpen(true);
    }, [channels]);

    /** 새 프로젝트 Query를 제거해 닫기 또는 저장 이후 모달이 다시 열리지 않게 합니다. */
    const clearCreateQuery = () => {
        if (params.get('create') !== 'true') return;

        const next = new URLSearchParams(params);
        next.delete('create');

        // 미저장 확인을 이미 마친 내부 상태 정리이므로 같은 탐색을 다시 차단하지 않습니다.
        allowNavigation.current = true;
        setParams(next, { replace: true });
        window.setTimeout(() => {
            allowNavigation.current = false;
        }, 0);
    };

    /** 목록의 생성 동작도 직접 링크·새로고침이 가능한 URL 상태로 전환합니다. */
    const requestCreateForm = () => {
        if (!user || !currentWorkspace) return;
        // 상세에서 돌아온 뒤에는 이전 카드 대신 지금 누른 생성 버튼이 보이는 위치를 복원합니다.
        const state = rememberProjectListPosition(user.userId, currentWorkspace.workspaceId, params);
        const next = new URLSearchParams(params);
        next.set('create', 'true');
        setParams(next, { state });
    };

    /**
     * `/projects?create=true` 직접 접근·새로고침에서는 생성 모달을 복원합니다.
     * 뒤로 가기 등으로 Query가 사라지면 변경 없는 생성 모달도 함께 닫아 URL과 화면을 맞춥니다.
     */
    useEffect(() => {
        // 이력 이동이나 저장이 끝나기 전의 create Query로 모달을 다시 열면 최초 호출 버튼을 잃습니다.
        if (projectId !== null || allowNavigation.current || blocker.state !== 'unblocked') {
            return;
        }

        const createRequested = params.get('create') === 'true';

        if (createRequested && !modalOpen) {
            openForm();
            return;
        }

        if (!createRequested && modalOpen && editingProject === null) {
            setModalOpen(false);
            setForm(EMPTY_FORM);
            setInitialForm(EMPTY_FORM);
            setErrors({});
        }
    }, [blocker.state, currentWorkspace?.workspaceId, editingProject, modalOpen, openForm, params, projectId]);

    /** 변경된 필드 값을 저장하고 해당 서버 오류를 지웁니다. */
    const change = (field: keyof FormValues, value: string) => {
        setForm(current => ({ ...current, [field]: value }));
        setErrors(current => ({ ...current, [field]: undefined }));
    };

    /** 미저장 확인을 통과할 때만 모달을 닫습니다. */
    const closeForm = () => {
        if (savingForm) return;
        if (dirty && !window.confirm('저장하지 않은 변경사항이 있습니다. 변경사항을 버리고 닫을까요?')) return;
        setModalOpen(false); setEditingProject(null); setForm(EMPTY_FORM);
        clearCreateQuery();
    };

    /** 입력값을 API 요청으로 변환해 생성 또는 수정을 수행합니다. */
    const submit = async (event: React.SubmitEvent<HTMLFormElement>) => {
        event.preventDefault();
        if (submitting || !channels.length) return;
        const submittedForm = event.currentTarget;
        if (!currentWorkspace || !form.videoType) { setErrors(current => ({ ...current, videoType: '기본 콘텐츠 유형을 선택해 주세요.' })); return; }
        if (editingProject && isAdmin && Number(form.projectGroupId || 0) !== (editingProject.projectGroupId ?? 0)) {
            const hasFinance = [editingProject.workerAmount, editingProject.directExpenseAmount, editingProject.directRevenueAmount]
                .some(value => value !== undefined && value !== '0.00');
            if (hasFinance && !window.confirm('프로젝트 그룹을 변경할까요? 작업자 금액과 직접 비용·수익의 그룹 집계가 이동합니다. 그룹에 직접 등록한 비용·수익은 이동하지 않습니다.')) return;
        }
        setSubmitting(true); setErrors({});
        const base: SaveProjectRequest = { title: form.title, content: form.content, channelId: Number(form.channelId), projectGroupId: form.projectGroupId ? Number(form.projectGroupId) : null, videoType: form.videoType, status: form.status, dueDate: form.dueDate, plannedUploadDate: form.plannedUploadDate };
        const readRequestId = latestReadRequestIdRef.current;
        const response = await (editingProject
            ? updateWorkspaceProject(currentWorkspace.workspaceId, editingProject.projectId, base, context, editingProject.version)
            : createWorkspaceProject(currentWorkspace.workspaceId, base, context)
        ).catch(toApiFailureResponse);
        setSubmitting(false);
        // 세션 종료 등으로 원래 폼을 벗어난 경우 뒤늦은 응답으로 현재 이력을 교체하지 않습니다.
        if (formRef.current !== submittedForm || activeViewContextRef.current !== viewContextKey) return;
        if (!response.success) {
            if (response.errorCode === 'PROJECT_VERSION_CONFLICT') {
                setModalOpen(false);
                setFeedback({ type: 'error', message: response.message });
                void loadDetail();
                return;
            }
            const next: Errors = {};
            response.errors?.forEach(item => {
                if (item.field in EMPTY_FORM) next[item.field as keyof FormValues] = item.reason;
            });
            if (Object.keys(next).length === 0) next.form = response.message;
            setErrors(next);
            return;
        }
        setModalOpen(false); setEditingProject(null); setFeedback({ type: 'success', message: response.message ?? '프로젝트를 저장했습니다.' });
        if (editingProject) {
            // EDIT 권한이 유지돼도 저장 중 소유자가 바뀌었다면 이전 상세 응답을 그대로 노출하지 않습니다.
            if (readRequestId === latestReadRequestIdRef.current) setDetail(response.data);
            else void loadDetail();
        } else {
            // 저장된 생성 폼이 뒤로가기로 다시 열리지 않도록 현재 이력을 상세 화면으로 교체합니다.
            allowNavigation.current = true;
            navigate(`/projects/${response.data.projectId}`, { replace: true, state: readProjectListState(location.state) });
        }
    };

    /** 변경을 시작한 뒤 다른 탭에서 다시 조회한 상세나 삭제 상태를 이전 응답으로 덮지 않습니다. */
    const applyDetailChange = (updated: ProjectDetailResponse) => {
        setDetail(current => current === detail ? updated : current);
    };

    /** 보관 또는 복원 결과를 상세에 반영합니다. */
    const archive = async () => {
        if (!currentWorkspace || !detail) return;
        if (!isArchiveActionAvailable(detail)) return;
        const next = detail.archivedAt === null;
        if (!window.confirm(next ? '이 프로젝트를 보관할까요?' : '이 프로젝트를 활성 목록으로 복원할까요?')) return;
        const response = await setWorkspaceProjectArchived(currentWorkspace.workspaceId, detail.projectId, next, context, detail.version);
        if (!response.success && response.errorCode === 'PROJECT_VERSION_CONFLICT') void loadDetail();
        if (response.success) { applyDetailChange(response.data); setFeedback({ type: 'success', message: response.message ?? '' }); } else setFeedback({ type: 'error', message: response.message });
    };

    /** 논리 삭제 안내를 확인한 뒤 목록으로 돌아갑니다. */
    const remove = async () => {
        if (!currentWorkspace || !detail) return;
        const isCurrent = () => activeViewContextRef.current === viewContextKey;
        if (submitting) return;
        setSubmitting(true);
        const response = await deleteViewedProject(detail, isAdmin, isCurrent).catch(toApiFailureResponse);
        setSubmitting(false);
        if (!response || !isCurrent()) return;
        if (!response.success && response.errorCode.includes('VERSION')) void loadDetail();
        if (response.success) {
            const { to, state } = projectListDestination(location.state);
            navigate(to, { replace: true, state });
        } else setFeedback({ type: 'error', message: response.message });
    };

    /** 상세 정보의 인라인 선택값만 PATCH해 다른 프로젝트 기본 정보를 덮어쓰지 않습니다. */
    const changeProjectStatus = async (status: ProjectStatus) => {
        if (!currentWorkspace || !detail || status === detail.status) return false;
        setSubmitting(true);
        setFeedback(null);
        const response = await updateWorkspaceProjectStatus(
            currentWorkspace.workspaceId,
            detail.projectId,
            status,
            context, detail.version
        );
        setSubmitting(false);
        if (response.success) applyDetailChange(response.data);
        else if (response.errorCode === 'PROJECT_VERSION_CONFLICT') void loadDetail();
        setFeedback({ type: response.success ? 'success' : 'error', message: response.message ?? '' });
        return response.success;
    };

    /** 낙관적 잠금 충돌은 기존 입력을 자동 재시도하지 않고 최신 상세로 복구합니다. */
    const handleYouTubeConflict = async (message: string) => {
        setYoutubeModal(null);
        setFeedback({ type: 'error', message });
        await loadDetail();
    };

    /** 결과물 생성·수정 모달을 Project 제안값 또는 현재 값으로 엽니다. */
    const openContentForm = (content: VideoContentResponse | null = null) => {
        if (!detail) return;
        setYoutubeModal({ kind: 'CONTENT_FORM', content, title: content?.title ?? detail.title, videoType: content?.videoType ?? detail.videoType, youtubeVideo: '', channelId: String(detail.channelId), publishedAt: localPublicationTime(new Date().toISOString()), duplicateLocation: null, fieldErrors: {}, error: null });
    };

    /** 콘텐츠와 선택한 최초 동영상을 함께 저장합니다. */
    const submitContentForm = async () => {
        if (!currentWorkspace || !detail || youtubeModal?.kind !== 'CONTENT_FORM') return;
        const channelId = publicationChannelId(youtubeModal.channelId, channels);
        if (!youtubeModal.content && youtubeModal.youtubeVideo.trim() && channelId === null) return;
        setYoutubeSubmitting(true);
        const response = youtubeModal.content
            ? await updateVideoContent(youtubeModal.content.videoContentId, { title: youtubeModal.title, videoType: youtubeModal.videoType, expectedVersion: youtubeModal.content.version })
            : await createProjectVideoContent(detail.projectId, {
                title: youtubeModal.title,
                videoType: youtubeModal.videoType,
                initialPublication: youtubeModal.youtubeVideo.trim() && channelId !== null ? {
                    youtubeVideo: youtubeModal.youtubeVideo,
                    channelId,
                    publishedAt: youtubeModal.publishedAt ? new Date(youtubeModal.publishedAt).toISOString() : null,
                } : null
            });
        setYoutubeSubmitting(false);
        if (activeViewContextRef.current !== viewContextKey) return;
        if (response.success) {
            void loadDetail(); setYoutubeModal(null); setFeedback({ type: 'success', message: response.message ?? '반영했습니다.' });
        } else if (isVideoConflict(response.errorCode)) {
            await handleYouTubeConflict(response.message);
        } else {
            const errors = youtubeFormErrors(response, ['title', 'youtubeVideo', 'channelId', 'publishedAt']);
            const duplicateLocation = response.errorCode === 'DUPLICATE_YOUTUBE_VIDEO' && isDuplicateYouTubeVideoLocation(response.data) ? response.data : null;
            setYoutubeModal(current => current?.kind === 'CONTENT_FORM'
                ? { ...current, duplicateLocation, ...errors }
                : current);
        }
    };

    /** 게시물 등록 또는 일반 정보 수정 모달을 엽니다. */
    const openPublicationForm = (content: VideoContentResponse, publication: YouTubePublicationResponse | null = null) => {
        if (!detail) return;
        setYoutubeModal({ kind: 'PUBLICATION_FORM', content, publication, youtubeVideo: '', channelId: String(publication?.channelId ?? detail.channelId), publishedAt: publication ? localPublicationTime(publication.publishedAt) : localPublicationTime(new Date().toISOString()), duplicateLocation: null, fieldErrors: {}, error: null });
    };

    /** 채널 변경 또는 등록으로 대체되는 현재 게시물을 먼저 확인합니다. */
    const submitPublicationForm = async () => {
        if (!currentWorkspace || !detail || youtubeModal?.kind !== 'PUBLICATION_FORM') return;
        const channelId = publicationChannelId(youtubeModal.channelId, channels, youtubeModal.publication);
        if (channelId === null) return;
        const current = youtubeModal.publication && youtubeModal.publication.lifecycleStatus !== 'CURRENT' ? undefined : youtubeModal.content.publications.find(item => item.publicationId !== youtubeModal.publication?.publicationId && item.channelId === channelId && item.lifecycleStatus === 'CURRENT');
        if (current && !window.confirm(`${current.channelName}의 게시 중 영상 ${current.youtubeVideoId}을 대체할까요?`)) return;
        setYoutubeSubmitting(true);
        const response = youtubeModal.publication
            ? await updateYouTubePublication(youtubeModal.publication.publicationId, {
                ...publicationChanges(youtubeModal.publication, channelId, youtubeModal.publishedAt),
                replaceCurrentPublicationId: current?.publicationId ?? null,
                replaceCurrentPublicationVersion: current?.version ?? null
            })
            : await createYouTubePublication(youtubeModal.content.videoContentId, {
                channelId, youtubeVideo: youtubeModal.youtubeVideo,
                publishedAt: youtubeModal.publishedAt ? new Date(youtubeModal.publishedAt).toISOString() : null,
                supersedesPublicationId: current?.publicationId ?? null,
                supersedesPublicationVersion: current?.version ?? null
            });
        setYoutubeSubmitting(false);
        if (activeViewContextRef.current !== viewContextKey) return;
        if (response.success) {
            void loadDetail(); setYoutubeModal(null); setFeedback({ type: 'success', message: response.message ?? '반영했습니다.' });
        } else if (isVideoConflict(response.errorCode)) await handleYouTubeConflict(response.message);
        else {
            const duplicateLocation = response.errorCode === 'DUPLICATE_YOUTUBE_VIDEO' && isDuplicateYouTubeVideoLocation(response.data) ? response.data : null;
            const errors = youtubeFormErrors(response, youtubeModal.publication ? ['channelId', 'publishedAt'] : ['youtubeVideo', 'channelId', 'publishedAt']);
            setYoutubeModal(value => value?.kind === 'PUBLICATION_FORM' ? { ...value, duplicateLocation, ...errors } : value);
        }
    };

    /** 연결 관리 모달의 현재 연결과 검색 후보를 다시 조회합니다. */
    const loadConnectionCandidates = async (content: VideoContentResponse, keyword = '', page = 1) => {
        if (!currentWorkspace || !detail) return;
        const requestId = ++latestConnectionRequestIdRef.current;
        setYoutubeModal(previous => {
            const current = previous?.kind === 'CONNECTIONS' && previous.content.videoContentId === content.videoContentId ? previous : null;
            return {
                kind: 'CONNECTIONS', content, connectedProjects: current?.connectedProjects ?? [],
                candidates: [], keyword: current?.keyword ?? keyword, appliedKeyword: keyword,
                page, totalPages: 1, requestId, readOnly: detail.archivedAt !== null, loading: true, error: null
            };
        });
        const response = await getVideoContentProjectCandidates(detail.projectId, content.videoContentId, keyword, page);
        if (activeViewContextRef.current !== viewContextKey) return;
        setYoutubeModal(current => {
            if (current?.kind !== 'CONNECTIONS' || current.requestId !== requestId) return current;
            if (!response.success) return { ...current, loading: false, error: response.message };
            const { connectedProjects, items, page: resolvedPage, totalPages } = response.data;
            return { ...current, connectedProjects, candidates: items, page: resolvedPage, totalPages, loading: false };
        });
    };

    /** 한 건씩 Project 연결을 추가하거나 해제하고 최신 version으로 모달을 갱신합니다. */
    const mutateConnection = async (candidate: VideoContentProjectCandidate) => {
        if (!currentWorkspace || !detail || youtubeModal?.kind !== 'CONNECTIONS') return;
        const requestId = latestConnectionRequestIdRef.current;
        setYoutubeSubmitting(true);
        const response = await changeConnection(youtubeModal.content.videoContentId, candidate, youtubeModal.content.version);
        const latest = response.success && activeViewContextRef.current === viewContextKey ? await loadDetail() : undefined;
        setYoutubeSubmitting(false);
        if (activeViewContextRef.current !== viewContextKey) return;
        if (response.success) {
            if (requestId !== latestConnectionRequestIdRef.current) return;
            const content = latest?.videoContents.find(item => item.videoContentId === youtubeModal.content.videoContentId);
            if (content) await loadConnectionCandidates(content, youtubeModal.appliedKeyword, youtubeModal.page);
            else setYoutubeModal(null);
            setFeedback({ type: 'success', message: response.message ?? '반영했습니다.' });
        } else if (isVideoConflict(response.errorCode)) await handleYouTubeConflict(response.message);
        else setYoutubeModal(current => current?.kind === 'CONNECTIONS'
            ? { ...current, error: response.message }
            : current);
    };

    /** 대표 Project 변경 모달에 연결 Project 이름과 그룹을 준비합니다. */
    const openPrimaryForm = async (content: VideoContentResponse) => {
        if (!currentWorkspace || !detail) return;
        const requestId = ++latestConnectionRequestIdRef.current;
        setYoutubeSubmitting(true);
        const response = await getVideoContentProjectCandidates(detail.projectId, content.videoContentId);
        setYoutubeSubmitting(false);
        if (activeViewContextRef.current !== viewContextKey || requestId !== latestConnectionRequestIdRef.current) return;
        if (!response.success) {
            setFeedback({ type: 'error', message: response.message });
            return;
        }
        const linked = response.data.connectedProjects;
        const primary = linked.find(row => row.primary);
        const candidates = linked.filter(row => !row.primary && !row.archived && row.canManage && !primary?.archived
            && (isAdmin || (primary?.canManage && primary.projectGroupId === row.projectGroupId)));
        const { videoContentId, version } = content;
        setYoutubeModal({ kind: 'PRIMARY_FORM', content: { videoContentId, version }, candidates, projectId: String(candidates[0]?.projectId ?? ''), reasonType: 'MERGED', reason: '', error: null });
    };

    /** 대표 프로젝트와 변경 사유를 함께 저장합니다. */
    const submitPrimaryForm = async () => {
        if (!currentWorkspace || !detail || youtubeModal?.kind !== 'PRIMARY_FORM') return;
        setYoutubeSubmitting(true);
        const response = await changeVideoContentPrimaryProject(youtubeModal.content.videoContentId, { primaryProjectId: Number(youtubeModal.projectId), changeReasonType: youtubeModal.reasonType, changeReason: youtubeModal.reason || null, expectedVersion: youtubeModal.content.version });
        setYoutubeSubmitting(false);
        if (activeViewContextRef.current !== viewContextKey) return;
        if (response.success) {
            void loadDetail();
            setYoutubeModal(null);
            setFeedback({ type: 'success', message: response.message ?? '반영했습니다.' });
        } else if (isVideoConflict(response.errorCode)) await handleYouTubeConflict(response.message);
        else {
            // 후보 목록이 바뀌어도 같은 영상·선택에 대한 응답은 현재 입력에 반영합니다.
            setYoutubeModal(state => {
                if (state?.kind !== 'PRIMARY_FORM' || state.content !== youtubeModal.content || state.projectId !== youtubeModal.projectId) return state;
                return { ...state, error: response.message };
            });
        }
    };

    /** 확인 모달에서 게시·공유 이력이 없는 영상의 물리 삭제를 요청합니다. */
    const submitContentDeletion = async () => {
        if (!currentWorkspace || !detail || youtubeModal?.kind !== 'CONTENT_DELETE') return;
        setYoutubeSubmitting(true);
        const response = await deleteProjectVideoContent(youtubeModal.content.videoContentId, youtubeModal.content.version);
        setYoutubeSubmitting(false);
        if (activeViewContextRef.current !== viewContextKey) return;
        if (response.success) {
            void loadDetail();
            setYoutubeModal(null);
            setFeedback({ type: 'success', message: response.message ?? '영상을 삭제했습니다.' });
        } else if (response.errorCode === 'VIDEO_CONTENT_VERSION_CONFLICT') {
            await handleYouTubeConflict(response.message);
        } else {
            setYoutubeModal(current => current?.kind === 'CONTENT_DELETE' ? { ...current, error: response.message } : current);
        }
    };

    /** 동기화 실패도 마지막 성공값과 오류 상태를 서버에서 다시 읽습니다. */
    const mutatePublication = async (content: VideoContentResponse, publication: YouTubePublicationResponse, action: 'sync' | 'unavailable' | 'incorrect' | 'restore') => {
        if (!currentWorkspace || !detail) return;
        if (youtubeSubmitting) return;
        const { publicationId, version } = publication;
        const current = action === 'restore' ? content.publications.find(item =>
            item.channelId === publication.channelId && item.lifecycleStatus === 'CURRENT') : undefined;
        if (current && !window.confirm(`${current.channelName}의 게시 중 영상 ${current.youtubeVideoId}을 대체하고 복원할까요?`)) return;
        const reason: YouTubeRemovalReason | null = action === 'incorrect' ? 'INCORRECT'
            : action === 'unavailable' ? 'UNAVAILABLE' : null;
        if (reason && !window.confirm(reason === 'INCORRECT' ? '잘못 연결한 동영상으로 처리할까요?' : '게시를 종료할까요?')) return;
        setYoutubeSubmitting(true);
        const response = action === 'sync'
            ? await syncYouTubePublication(publicationId)
            : await changeLifecycle(publicationId, version, reason, current);
        setYoutubeSubmitting(false);
        if (activeViewContextRef.current !== viewContextKey) return;
        void loadDetail();
        setFeedback({ type: response.success ? 'success' : 'error', message: response.message ?? '반영했습니다.' });
    };

    /** 중복 동영상 오류에서 조회 가능한 기존 콘텐츠로 이동합니다. */
    const openDuplicateLocation = (duplicate: DuplicateYouTubeVideoLocation) => {
        if (!duplicate.canAccess) return;
        setYoutubeModal(null);
        navigate(`/projects/${duplicate.projectId}/videos?videoContentId=${duplicate.videoContentId}`, {
            state: readProjectListState(location.state)
        });
    };

    const activeMember = detail?.members.find(member => member.userId === user?.userId && member.active);
    const canEdit = isAdmin || activeMember?.permission === 'EDIT';
    const canManage = isAdmin || activeMember?.isOwner === true;
    const channelNotice = currentChannels?.error
        ? <FeedbackMessage type="error" message={currentChannels.error.message}
            onRetry={isRetryableReadError(currentChannels.error.errorCode) ? loadChannels : undefined} />
        : currentChannels && channels.length === 0
            ? <FeedbackMessage type="info" message="사용 중인 채널이 없습니다." />
            : null;
    return <section className="project-area-page">
        {!loading && detail && detail.projectId === projectId && detail.workspaceId === currentWorkspace?.workspaceId &&
            <ProjectAccessCheck project={detail} context={context} />}
        {!modalOpen && !youtubeModal && projectId === null && channelNotice}
        {projectId === null
            ? <><ProjectAreaTabs /><ProjectList projects={projectList?.items ?? []} channels={channels} groups={groups} loading={loading} error={error?.message ?? null} onRetry={error?.retryable ? loadList : undefined} params={params} totalPages={projectList?.totalPages ?? 1} onFilter={setFilter} onResetFilters={() => setParams(new URLSearchParams(), { replace: true })} onCreate={requestCreateForm} /></>
            : <ProjectDetailView detail={detail} loading={loading} error={error?.message ?? null} onRetry={error?.retryable ? loadDetail : undefined} feedback={feedback} isWorkspaceManager={isAdmin} canEdit={canEdit} canManage={canManage} statusSubmitting={submitting || youtubeSubmitting} onStatusChange={changeProjectStatus} onEdit={() => detail && openForm(detail)} onArchive={() => void archive()} onDelete={() => void remove()} onAddVideoContent={() => openContentForm()} onEditVideoContent={openContentForm} onDeleteVideoContent={content => setYoutubeModal({ kind: 'CONTENT_DELETE', content, error: null })} onManageConnections={content => void loadConnectionCandidates(content)} onChangePrimaryProject={content => void openPrimaryForm(content)} onShowContentHistory={content => setYoutubeModal({ kind: 'CONTENT_HISTORY', content })} onAddPublication={content => openPublicationForm(content)} onEditPublication={openPublicationForm} onShowPublicationHistory={publication => setYoutubeModal({ kind: 'PUBLICATION_HISTORY', publication })} onPublicationAction={(content, publication, action) => void mutatePublication(content, publication, action)} />}
        {modalOpen && <ModalDialog closeDisabled={submitting} titleId="project-form-title" title={editingProject ? '프로젝트 수정' : '새 프로젝트'} description={editingProject ? '프로젝트 기본 정보와 일정을 수정합니다.' : '영상 제작 과정의 기본 정보와 시작 상태를 설정합니다.'} onRequestClose={closeForm}>
            {channelNotice}
            <ProjectForm formRef={formRef} values={form} errors={errors} channels={channels} groups={groups} edit={editingProject !== null} admin={isAdmin} submitting={submitting} onChange={change} onSubmit={submit} onCancel={closeForm} />
        </ModalDialog>}
        {youtubeModal && <YouTubeManagementModal state={youtubeModal} channelNotice={channelNotice} channels={channels} submitting={youtubeSubmitting} onChange={setYoutubeModal} onClose={() => setYoutubeModal(null)} onOpenDuplicateLocation={openDuplicateLocation} onSubmitContent={() => void submitContentForm()} onSubmitContentDeletion={() => void submitContentDeletion()} onSubmitPublication={() => void submitPublicationForm()} onSearchConnections={(keyword, page) => youtubeModal.kind === 'CONNECTIONS' && void loadConnectionCandidates(youtubeModal.content, keyword, page)} onMutateConnection={candidate => void mutateConnection(candidate)} onSubmitPrimary={() => void submitPrimaryForm()} />}
    </section>;
}

type ProjectAccessGuide = {
    label: string;
    reason: string;
    allowed: string[];
    restricted: string[];
};

type OpenProjectAccess = {
    projectId: number;
    pinned: boolean;
};

const PROJECT_ACCESS_LABEL: Record<ProjectAccessRole, string> = {
    PROJECT_OWNER: '프로젝트 소유자',
    PROJECT_EDITOR: '편집 참여',
    PROJECT_VIEWER: '보기 참여',
    WORKSPACE_ADMIN: '제작팀 관리자',
    WORKSPACE_OWNER: '제작팀 소유자'
};

/** 접근 역할과 현재 상태를 조합해 실제 화면에서 가능한 기능 안내를 만듭니다. */
function getProjectAccessGuide(project: ProjectListItemResponse): ProjectAccessGuide {
    const role = project.myAccessRole;
    const label = PROJECT_ACCESS_LABEL[role];
    const canEdit = role !== 'PROJECT_VIEWER';
    const canManage = role === 'PROJECT_OWNER' || role === 'WORKSPACE_ADMIN' || role === 'WORKSPACE_OWNER';
    const canManageFinance = role === 'WORKSPACE_ADMIN' || role === 'WORKSPACE_OWNER';
    const canArchiveNow = project.archivedAt !== null || project.status === 'UPLOADED' || project.status === 'CANCELLED';
    const allowed = ['프로젝트 상세와 작업·참여 현황 조회'];
    const restricted: string[] = [];

    if (canEdit) allowed.push('기본 정보·상태·일정 수정', 'YouTube 영상 연결과 성과 동기화');
    else restricted.push('프로젝트 내용 수정과 YouTube 관리');

    if (canManageFinance) allowed.push('프로젝트 그룹 및 직접 비용·수익 확인');
    else restricted.push('프로젝트 그룹 및 직접 비용·수익 확인');

    if (canManage) {
        allowed.push('프로젝트 삭제');
        if (canArchiveNow) allowed.push(project.archivedAt ? '활성 목록으로 복원' : '프로젝트 보관');
        else restricted.push('보관은 업로드 완료 또는 제작 취소 상태에서 가능');
    } else restricted.push('프로젝트 보관과 삭제');

    const reason = role === 'PROJECT_OWNER'
        ? '당신은 이 프로젝트의 소유자입니다.'
        : role === 'PROJECT_EDITOR'
            ? '당신은 이 프로젝트의 편집 참여자로 등록되어 있습니다.'
            : role === 'PROJECT_VIEWER'
                ? '당신은 이 프로젝트의 보기 참여자로 등록되어 있습니다.'
                : role === 'WORKSPACE_ADMIN'
                    ? '당신은 제작팀 관리자 권한으로 모든 프로젝트를 볼 수 있습니다.'
                    : '당신은 제작팀 소유자 권한으로 모든 프로젝트를 볼 수 있습니다.';

    return { label, reason, allowed, restricted };
}

/** 역할 배지의 hover·focus 미리보기와 click·touch 고정 팝오버를 제공합니다. */
function ProjectAccessBadge({ project, open, pinned, onPreview, onPreviewEnd, onToggle, onClose }: { project: ProjectListItemResponse; open: boolean; pinned: boolean; onPreview: () => void; onPreviewEnd: () => void; onToggle: () => void; onClose: () => void }) {
    const wrapperRef = useRef<HTMLDivElement>(null);
    const guide = getProjectAccessGuide(project);
    const popoverId = `project-access-guide-${project.projectId}`;
    const titleId = `${popoverId}-title`;
    const roleClass = project.myAccessRole.toLocaleLowerCase().replaceAll('_', '-');

    useEffect(() => {
        if (!open) return;

        /** 고정 여부와 관계없이 바깥 클릭과 Escape로 팝오버를 닫습니다. */
        const handlePointerDown = (event: PointerEvent) => {
            if (!wrapperRef.current?.contains(event.target as Node)) onClose();
        };
        const handleKeyDown = (event: KeyboardEvent) => {
            if (event.key === 'Escape') onClose();
        };

        document.addEventListener('pointerdown', handlePointerDown);
        document.addEventListener('keydown', handleKeyDown);
        return () => {
            document.removeEventListener('pointerdown', handlePointerDown);
            document.removeEventListener('keydown', handleKeyDown);
        };
    }, [onClose, open]);

    return (
        <div
            ref={wrapperRef}
            className={`project-access project-access--${roleClass}`}
            onMouseEnter={onPreview}
            onMouseLeave={onPreviewEnd}
            onFocus={onPreview}
            onBlur={event => {
                if (!pinned && !event.currentTarget.contains(event.relatedTarget)) onPreviewEnd();
            }}
        >
            <button
                type="button"
                className="project-access__trigger"
                aria-expanded={open}
                aria-haspopup="dialog"
                aria-controls={popoverId}
                onClick={event => {
                    event.stopPropagation();
                    onToggle();
                }}
            >
                <span>내 역할</span>
                <strong>{guide.label}</strong>
            </button>
            {open && (
                <section id={popoverId} className="project-access__popover" role="dialog" aria-labelledby={titleId}>
                    <p className="project-access__eyebrow">이 프로젝트에서의 내 역할</p>
                    <h3 id={titleId}>{guide.label}</h3>
                    <p>{guide.reason}</p>
                    <strong>할 수 있는 일</strong>
                    <ul>{guide.allowed.map(item => <li key={item}>{item}</li>)}</ul>
                    <strong>제한되는 일</strong>
                    <ul>{guide.restricted.map(item => <li key={item}>{item}</li>)}</ul>
                </section>
            )}
        </div>
    );
}

/** 프로젝트 URL 필터와 카드 목록을 표시합니다. */
function ProjectList({ projects, channels, groups, loading, error, onRetry, params, totalPages, onFilter, onResetFilters, onCreate }: { projects: ProjectListItemResponse[]; channels: WorkspaceChannelListItem[]; groups: import('../api/rest/projects').GroupOption[]; loading: boolean; error: string | null; onRetry?: () => void; params: URLSearchParams; totalPages: number; onFilter: (key: string, value: string) => void; onResetFilters: () => void; onCreate: () => void }) {
    const [openAccess, setOpenAccess] = useState<OpenProjectAccess | null>(null);
    const navigate = useNavigate();
    const { user } = useAuth();
    const { currentWorkspace } = useWorkspace();
    const archived = params.get('view') === 'archived';
    const page = Number(params.get('page')) || 1;

    /** 현재 탭에서 상세를 열 때만 클릭 직전의 실제 스크롤 위치를 기록합니다. */
    const openProject = (event: React.MouseEvent<HTMLAnchorElement>) => {
        if (!user || !currentWorkspace || event.defaultPrevented || event.button !== 0
            || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
        event.preventDefault();
        const state = rememberProjectListPosition(user.userId, currentWorkspace.workspaceId, params);
        navigate(event.currentTarget.pathname, { state });
    };

    /** 고정된 팝오버가 없을 때만 hover·focus 대상을 미리 표시합니다. */
    const previewAccess = (projectId: number) => {
        setOpenAccess(current => current?.pinned ? current : { projectId, pinned: false });
    };

    /** 현재 항목이 hover·focus로 열린 경우에만 미리보기를 닫습니다. */
    const endAccessPreview = (projectId: number) => {
        setOpenAccess(current => current?.projectId === projectId && !current.pinned ? null : current);
    };

    /** click·touch는 해당 역할 안내를 고정하고 같은 배지를 다시 누르면 닫습니다. */
    const toggleAccess = (projectId: number) => {
        setOpenAccess(current => current?.projectId === projectId && current.pinned ? null : { projectId, pinned: true });
    };

    return (
        <>
            <header className="project-header">
                <div><p className="project-group-eyebrow">VIDEO PROJECTS</p><h1 data-modal-list tabIndex={-1}>프로젝트</h1><p>영상 한 편의 기획부터 업로드와 성과까지 관리합니다.</p></div>
                <button className="project-button project-button--primary" onClick={onCreate}>새 프로젝트</button>
            </header>
            <nav className="project-view-tabs" aria-label="프로젝트 보기">
                <button aria-current={!archived ? 'page' : undefined} className={!archived ? 'is-active' : ''} onClick={() => onFilter('view', 'active')}>진행 프로젝트</button>
                <button aria-current={archived ? 'page' : undefined} className={archived ? 'is-active' : ''} onClick={() => onFilter('view', 'archived')}>보관함</button>
            </nav>
            <FilterCard label="프로젝트 필터" onReset={onResetFilters} resetDisabled={params.size === 0}>
                <label><span>검색</span><CompositionSafeSearchInput value={params.get('keyword') ?? ''} placeholder="제목 또는 내용" onValueChange={value => onFilter('keyword', value)} /></label>
                <label><span>상태</span><select value={params.get('status') ?? 'ALL'} onChange={event => onFilter('status', event.target.value)}><option value="ALL">전체</option>{Object.entries(STATUS_LABEL).map(([value, label]) => <option key={value} value={value}>{label}</option>)}</select></label>
                <label><span>채널</span><select value={params.get('channelId') ?? ''} onChange={event => onFilter('channelId', event.target.value)}><option value="">전체</option>{channels.map(item => <option key={item.channelId} value={item.channelId}>{item.name}</option>)}</select></label>
                <label><span>프로젝트 그룹</span><select value={params.get('projectGroupId') ?? ''} onChange={event => onFilter('projectGroupId', event.target.value)}><option value="">전체</option>{groups.map(item => <option key={item.projectGroupId} value={item.projectGroupId}>{item.name}</option>)}</select></label>
                <label><span>참여 여부</span><select value={params.get('participation') ?? 'ALL'} onChange={event => onFilter('participation', event.target.value)}><option value="ALL">전체</option><option value="MINE">내가 참여한 프로젝트</option></select></label>
            </FilterCard>
            {loading ? <p className="project-state">프로젝트를 불러오는 중...</p> : error ? <FeedbackMessage type="error" message={error} onRetry={onRetry} /> : projects.length === 0 ? <div className="project-state"><strong>조건에 맞는 프로젝트가 없습니다.</strong></div> : (
                <>
                    <ul className="project-list">
                        {projects.map(project => {
                            const accessOpen = openAccess?.projectId === project.projectId;
                            return (
                                <li key={project.projectId} className={accessOpen ? 'project-card--popover-open' : undefined}>
                                    <div>
                                        <div className="project-card__badges">
                                            <span className={`project-status project-status--${project.status.toLowerCase()}`}>{STATUS_LABEL[project.status]}</span>
                                            <ProjectAccessBadge
                                                project={project}
                                                open={accessOpen}
                                                pinned={accessOpen && openAccess.pinned}
                                                onPreview={() => previewAccess(project.projectId)}
                                                onPreviewEnd={() => endAccessPreview(project.projectId)}
                                                onToggle={() => toggleAccess(project.projectId)}
                                                onClose={() => setOpenAccess(null)}
                                            />
                                        </div>
                                        <h2><Link to={`/projects/${project.projectId}`} onClick={openProject}>{project.title}</Link></h2>
                                        <p>{project.channelName} · {project.videoType === 'LONG' ? '롱폼' : '쇼츠'}</p>
                                    </div>
                                    <dl><div><dt>소유자</dt><dd>{project.ownerName}</dd></div><div><dt>작업</dt><dd>{project.completedTaskCount}/{project.taskCount}</dd></div><div><dt>마감일</dt><dd>{project.dueDate ?? '미정'}</dd></div><div><dt>그룹</dt><dd>{project.projectGroupName ?? '없음'}</dd></div></dl>
                                    <Link className="project-card__link" to={`/projects/${project.projectId}`} onClick={openProject}>상세 보기 →</Link>
                                </li>
                            );
                        })}
                    </ul>
                    <nav className="project-pagination" aria-label="프로젝트 페이지"><button disabled={page <= 1} onClick={() => onFilter('page', String(page - 1))}>이전</button><span>{page} / {totalPages}</span><button disabled={page >= totalPages} onClick={() => onFilter('page', String(page + 1))}>다음</button></nav>
                </>
            )}
        </>
    );
}


type ProjectDetailViewProps = {
    detail: ProjectDetailResponse | null;
    loading: boolean;
    error: string | null;
    onRetry?: () => void;
    feedback: Feedback | null;
    isWorkspaceManager: boolean;
    canEdit: boolean;
    canManage: boolean;
    statusSubmitting: boolean;
    onStatusChange: (status: ProjectStatus) => Promise<boolean>;
    onEdit: () => void;
    onArchive: () => void;
    onDelete: () => void;
    onAddVideoContent: () => void;
    onEditVideoContent: (content: VideoContentResponse) => void;
    onDeleteVideoContent: (content: VideoContentResponse) => void;
    onManageConnections: (content: VideoContentResponse) => void;
    onChangePrimaryProject: (content: VideoContentResponse) => void;
    onShowContentHistory: (content: VideoContentResponse) => void;
    onAddPublication: (content: VideoContentResponse) => void;
    onEditPublication: (content: VideoContentResponse, publication: YouTubePublicationResponse) => void;
    onShowPublicationHistory: (publication: YouTubePublicationResponse) => void;
    onPublicationAction: (content: VideoContentResponse, publication: YouTubePublicationResponse, action: 'sync' | 'unavailable' | 'incorrect' | 'restore') => void;
};

/** 선택한 Project 상태에 따라 실제 동작에서 주의할 점을 짧게 안내합니다. */
function getProjectStatusGuidance(status: ProjectStatus, archived: boolean): string {
    if (archived && (status === 'PLANNING' || status === 'EDITING' || status === 'REVIEW')) {
        return '이 상태로 변경하면 프로젝트 보관이 자동으로 해제됩니다.';
    }
    if (status === 'UPLOADED') return '콘텐츠나 YouTube 동영상을 자동으로 만들지는 않습니다.';
    if (status === 'CANCELLED') return '제작 취소로 표시되며 나중에 다른 상태로 변경해 다시 진행할 수 있습니다.';
    return '프로젝트의 현재 제작 진행 단계를 표시합니다.';
}

/** URL 탭에 따라 프로젝트 기본 정보와 영상 결과물을 분리해 표시합니다. */
function ProjectDetailView({ detail, loading, error, onRetry, feedback, isWorkspaceManager, canEdit, canManage, statusSubmitting, onStatusChange, onEdit, onArchive, onDelete, onAddVideoContent, onEditVideoContent, onDeleteVideoContent, onManageConnections, onChangePrimaryProject, onShowContentHistory, onAddPublication, onEditPublication, onShowPublicationHistory, onPublicationAction }: ProjectDetailViewProps) {
    const canSeeRevenue = isWorkspaceManager;
    const location = useLocation();
    const [searchParams] = useSearchParams();
    const [selectedStatus, setSelectedStatus] = useState<ProjectStatus>(detail?.status ?? 'PLANNING');
    const [highlightedContentId, setHighlightedContentId] = useState<number | null>(null);
    const videoView = location.pathname.endsWith('/videos');
    const targetContentId = Number(searchParams.get('videoContentId')) || null;

    /** 저장 응답이나 다른 Project 조회로 상세가 바뀌면 인라인 선택값도 서버 상태에 맞춥니다. */
    useEffect(() => {
        if (detail) setSelectedStatus(detail.status);
    }, [detail]);

    /** 직접 이동한 콘텐츠 카드를 화면에 맞추고 잠시 강조합니다. */
    useEffect(() => {
        if (!videoView || !detail || targetContentId === null || !detail.videoContents.some(content => content.videoContentId === targetContentId)) {
            setHighlightedContentId(null);
            return;
        }
        setHighlightedContentId(targetContentId);
        const frame = window.requestAnimationFrame(() => {
            document.getElementById(`video-content-${targetContentId}`)?.scrollIntoView({ behavior: 'smooth', block: 'center' });
        });
        const timeout = window.setTimeout(() => setHighlightedContentId(null), 3000);
        return () => {
            window.cancelAnimationFrame(frame);
            window.clearTimeout(timeout);
        };
    }, [detail, targetContentId, videoView]);

    if (loading) return <p className="project-state">프로젝트를 불러오는 중...</p>;
    if (!detail || error) return <FeedbackMessage type="error" message={error ?? '프로젝트를 찾을 수 없습니다.'} onRetry={onRetry} />;

    const archiveActionAvailable = isArchiveActionAvailable(detail);
    const canEditContent = (canEdit || canManage) && !detail.archivedAt && !statusSubmitting;
    const archiveUnavailableMessage = '업로드 완료 또는 제작 취소 상태에서 보관할 수 있습니다.';
    const submitStatusChange = async () => {
        const changed = await onStatusChange(selectedStatus);
        if (!changed) setSelectedStatus(detail.status);
    };
    return (
        <>
            <ProjectDetailHeader projectId={detail.projectId} title={detail.title} channelName={detail.channelName} ownerName={detail.ownerName} status={detail.status}>
            {feedback && <FeedbackMessage type={feedback.type} message={feedback.message} />}
            {!videoView && (canEdit || canManage || canSeeRevenue) && (
                <div className="project-detail-management-actions">
                    {canSeeRevenue && <Link className="project-button" to={analyticsPath({ scopeType: 'PROJECT', projectId: detail.projectId })}>성과 분석</Link>}
                    {canEdit && <button className="project-button" onClick={onEdit}>기본 정보 수정</button>}
                    {canManage && <span className="project-action-tooltip" title={archiveActionAvailable ? undefined : archiveUnavailableMessage}>
                        <button className="project-button" disabled={!archiveActionAvailable} aria-label={archiveActionAvailable ? undefined : `보관: ${archiveUnavailableMessage}`} onClick={onArchive}>
                            {detail.archivedAt ? '복원' : '보관'}
                        </button>
                    </span>}
                    {canManage && <button className="project-button project-button--danger" disabled={statusSubmitting} onClick={onDelete}>삭제</button>}
                </div>
            )}
            {!videoView && canEdit && <section className="project-status-editor" aria-labelledby="project-status-editor-title">
                <div>
                    <h2 id="project-status-editor-title">프로젝트 상태</h2>
                    <p>{getProjectStatusGuidance(selectedStatus, detail.archivedAt !== null)}</p>
                </div>
                <fieldset disabled={statusSubmitting}>
                    <legend className="sr-only">변경할 프로젝트 상태</legend>
                    {Object.entries(STATUS_LABEL).map(([status, label]) => <label key={status} className={status === 'CANCELLED' ? 'project-status-editor__option project-status-editor__option--danger' : 'project-status-editor__option'}>
                        <input type="radio" name="project-detail-status" value={status} checked={selectedStatus === status} onChange={() => setSelectedStatus(status as ProjectStatus)} />
                        <span>{status === 'CANCELLED' ? '제작 취소' : label}</span>
                    </label>)}
                </fieldset>
                <button type="button" className="project-button project-button--primary" disabled={statusSubmitting || selectedStatus === detail.status} onClick={() => void submitStatusChange()}>{statusSubmitting ? '변경 중…' : '상태 변경'}</button>
            </section>}
            {!videoView && <div className="project-detail-grid">
                <article><h2>기본 정보</h2><p>{detail.content ?? '등록된 내용이 없습니다.'}</p><dl><div><dt>마감일</dt><dd>{detail.dueDate ?? '미정'}</dd></div><div><dt>업로드 예정일</dt><dd>{detail.plannedUploadDate ?? '미정'}</dd></div><div><dt>프로젝트 그룹</dt><dd>{detail.projectGroupName ?? '없음'}</dd></div></dl></article>
                <article><h2>작업 요약</h2><strong className="project-big-number">{detail.completedTaskCount}/{detail.taskCount}</strong><p>완료 / 전체 작업</p><ResourceNavigationLink to={`/projects/${detail.projectId}/tasks`} state={readProjectListState(location.state)} label="작업 관리로 이동" variant="detail" /></article>
                <article><h2>참여자</h2><ul>{detail.members.filter(item => item.active).map(item => <li key={item.workspaceMemberId}>{item.name}{item.isOwner ? ' 👑' : ''} <small>{item.permission === 'EDIT' ? '편집' : '보기'}</small></li>)}</ul></article>
            </div>}
            {videoView && <section className="project-video-contents">
                <header className="project-section__header"><div><h2>콘텐츠와 YouTube 동영상</h2><p>게시 전 콘텐츠와 실제 YouTube 동영상을 한곳에서 관리합니다.</p></div>{canEditContent && <button className="project-button project-button--primary" onClick={onAddVideoContent}>콘텐츠 추가</button>}</header>
                {detail.archivedAt && <p className="project-content-readonly">보관된 프로젝트에서는 콘텐츠와 동영상을 조회할 수 있습니다. 변경하려면 프로젝트를 복원해 주세요.</p>}
                {detail.videoContents.length === 0 ? <div className="project-state"><strong>아직 등록된 콘텐츠가 없습니다.</strong><p>{canEditContent ? '콘텐츠를 추가하면서 YouTube 동영상도 함께 연결할 수 있습니다.' : '콘텐츠가 등록되면 이곳에서 확인할 수 있습니다.'}</p></div> : detail.videoContents.map(content => {
                    const multipleLinks = content.connectedProjectCount > 1;
                    // 관리자는 모든 비삭제 프로젝트를 조회할 수 있습니다. 일반 멤버에게는 숨겨진 대표와 삭제된 대표를 구분해 노출하지 않습니다.
                    const historical = content.primaryProjectId === null && isWorkspaceManager;
                    const canChangePrimary = multipleLinks || historical;
                    const byChannel = [...content.publications.reduce((map, publication) => map.set(publication.channelId, [...(map.get(publication.channelId) ?? []), publication]), new Map<number, YouTubePublicationResponse[]>()).values()];
                    return (
                        <article id={`video-content-${content.videoContentId}`} className={`project-video-content${highlightedContentId === content.videoContentId ? ' project-video-content--highlighted' : ''}`} key={content.videoContentId}>
                            <header>
                                <div>
                                    <span>{content.videoType === 'LONG' ? '롱폼' : '쇼츠'}</span>
                                    <h3>{content.title}</h3>
                                    <p>대표 프로젝트 {historical ? '삭제됨 (역사적 대표)' : content.primaryProjectId === null ? '비공개' : `#${content.primaryProjectId}`} · 연결 프로젝트 {content.connectedProjectCount}개</p>
                                </div>
                                <div className="project-video-content__actions">
                                        {content.primaryProjectId === detail.projectId && <strong className="project-primary-badge">대표 프로젝트</strong>}
                                    {(canEditContent || detail.archivedAt) && <button className="project-button" onClick={() => onManageConnections(content)}>{detail.archivedAt ? '연결 보기' : '연결 관리'}</button>}
                                    {canEditContent && <>
                                        <button className="project-button project-button--primary" onClick={() => onAddPublication(content)}>YouTube 동영상 추가</button>
                                        <button className="project-button" onClick={() => onEditVideoContent(content)}>수정</button>
                                        {canChangePrimary && <button className="project-button" onClick={() => onChangePrimaryProject(content)}>대표 프로젝트 변경</button>}
                                        {content.publications.length === 0 && <span className="project-action-tooltip" title={multipleLinks ? '다른 프로젝트 연결을 먼저 해제해 주세요.' : undefined}>
                                            <button className="project-button project-button--danger" disabled={multipleLinks}
                                                aria-label={multipleLinks ? '콘텐츠 삭제: 다른 프로젝트 연결을 먼저 해제해 주세요.' : undefined}
                                                onClick={() => onDeleteVideoContent(content)}>콘텐츠 삭제</button>
                                        </span>}
                                    </>}
                                    <button className="project-button" onClick={() => onShowContentHistory(content)}>대표 변경 이력</button>
                                </div>
                            </header>
                            {byChannel.length > 0 ? <div className="project-publication-timelines">{byChannel.map(publications => <PublicationTimeline key={publications[0].channelId} content={content} publications={publications} canEdit={canEditContent} onAction={onPublicationAction} onEdit={onEditPublication} onShowHistory={onShowPublicationHistory} />)}</div> : <p className="project-empty-publication">연결된 YouTube 동영상이 없습니다.</p>}
                        </article>
                    );
                })}
            </section>}
            {!videoView && <section className="project-section"><h2>프로젝트 상태 변경 이력</h2><ol className="project-history">{[...detail.statusHistory].reverse().map((item, index) => <li key={`${item.changedAt}-${index}`}><strong>{STATUS_LABEL[item.status]}</strong><span>{new Date(item.changedAt).toLocaleString('ko-KR')} · {item.changedByName}</span></li>)}</ol></section>}
            </ProjectDetailHeader>
        </>
    );
}

const PRIMARY_REASON_LABEL: Record<PrimaryProjectChangeReasonType, string> = {
    MERGED: '합본 제작',
    CONNECTION_CORRECTION: '연결 정정',
    PERFORMANCE_ATTRIBUTION: '성과 귀속 변경',
    OTHER: '기타'
};

/** 중복 YouTube 동영상의 기존 등록 위치와 권한별 다음 행동을 안내합니다. */
function DuplicateYouTubeVideoNotice({ duplicate, onOpen }: { duplicate: DuplicateYouTubeVideoLocation; onOpen: (duplicate: DuplicateYouTubeVideoLocation) => void }) {
    return <aside className="youtube-duplicate-notice" role="status">
        <strong>이미 등록된 YouTube 동영상입니다.</strong>
        {duplicate.canAccess ? <>
            <dl>
                <div><dt>콘텐츠</dt><dd>{duplicate.contentTitle}</dd></div>
                <div><dt>프로젝트</dt><dd>{duplicate.projectTitle}</dd></div>
                <div><dt>채널</dt><dd>{duplicate.channelName}</dd></div>
            </dl>
            <button type="button" className="project-button project-button--primary" onClick={() => onOpen(duplicate)}>기존 콘텐츠 보기</button>
        </> : <p>제작팀의 다른 콘텐츠에 등록되어 있습니다. 확인하려면 프로젝트 관리자에게 문의해 주세요.</p>}
    </aside>;
}

/** 연결 프로젝트와 신규 후보에 같은 행 표시를 사용합니다. */
function ConnectionProjectList({ items, disabled, readOnly = false, onMutate }: { items: VideoContentProjectCandidate[]; disabled: boolean; readOnly?: boolean; onMutate: (item: VideoContentProjectCandidate) => void }) {
    return <ul>{items.map(item => {
        const reason = item.primary ? '대표 프로젝트를 먼저 변경해 주세요.'
            : item.archived ? '프로젝트를 복원한 뒤 연결을 변경할 수 있습니다.'
                : !item.canManage ? '이 프로젝트를 관리할 권한이 없습니다.' : undefined;
        return <li key={item.projectId}>
            <div><strong>{item.title}</strong><small>{item.projectGroupName ?? '프로젝트 그룹 없음'}{item.archived ? ' · 보관됨' : ''}</small></div>
            <div>
                {item.primary && <span className="project-primary-badge">대표 프로젝트</span>}
                {!readOnly && <button type="button" className={item.connected ? 'project-button project-button--danger' : 'project-button project-button--primary'} disabled={disabled || Boolean(reason)} title={reason} onClick={() => onMutate(item)}>{item.connected ? '연결 해제' : '연결'}</button>}
            </div>
        </li>;
    })}</ul>;
}

type YouTubeManagementModalProps = {
    state: YouTubeModalState;
    channelNotice: React.ReactNode;
    channels: WorkspaceChannelListItem[];
    submitting: boolean;
    onChange: React.Dispatch<React.SetStateAction<YouTubeModalState | null>>;
    onClose: () => void;
    onOpenDuplicateLocation: (duplicate: DuplicateYouTubeVideoLocation) => void;
    onSubmitContent: () => void;
    onSubmitContentDeletion: () => void;
    onSubmitPublication: () => void;
    onSearchConnections: (keyword: string, page?: number) => void;
    onMutateConnection: (candidate: VideoContentProjectCandidate) => void;
    onSubmitPrimary: () => void;
};

/** 영상 결과물·게시물의 입력, 연결과 이력을 목적별 전용 모달로 표시합니다. */
function YouTubeManagementModal({ state, channels, channelNotice, submitting, onChange, onClose, onOpenDuplicateLocation, onSubmitContent, onSubmitContentDeletion, onSubmitPublication, onSearchConnections, onMutateConnection, onSubmitPrimary }: YouTubeManagementModalProps) {
    const title = state.kind === 'CONTENT_FORM' ? state.content ? '콘텐츠 수정' : '콘텐츠 추가'
        : state.kind === 'PUBLICATION_FORM' ? state.publication ? '동영상 정보 수정' : 'YouTube 동영상 추가'
                : state.kind === 'CONNECTIONS' ? '프로젝트 연결 관리'
                    : state.kind === 'PRIMARY_FORM' ? '대표 프로젝트 변경'
                        : state.kind === 'CONTENT_DELETE' ? '콘텐츠 삭제'
                        : state.kind === 'CONTENT_HISTORY' ? '대표 프로젝트 변경 이력'
                            : '동영상 상태 이력';
    const description = state.kind === 'CONTENT_FORM' ? state.content ? '콘텐츠의 제목과 유형을 설정합니다.' : '콘텐츠와 YouTube 동영상을 한 번에 추가할 수 있습니다.'
        : state.kind === 'PUBLICATION_FORM' ? state.publication ? 'YouTube 동영상의 Channel과 게시 시점을 관리합니다.' : '기존 콘텐츠에 추가 업로드·재업로드 동영상을 연결합니다.'
                : state.kind === 'CONNECTIONS' ? '같은 제작팀의 관리 가능한 프로젝트를 연결하거나 해제합니다.'
                    : state.kind === 'PRIMARY_FORM' ? '연결된 프로젝트 중 새 대표를 선택합니다.'
                        : state.kind === 'CONTENT_DELETE' ? 'YouTube 동영상이 연결되지 않은 콘텐츠를 완전히 삭제합니다.'
                        : '저장된 변경 기록을 최신순으로 확인합니다.';

    const selectedChannelId = state.kind === 'PUBLICATION_FORM'
        ? publicationChannelId(state.channelId, channels, state.publication)
        : state.kind === 'CONTENT_FORM' ? publicationChannelId(state.channelId, channels) : null;

    return <ModalDialog closeDisabled={submitting} titleId="youtube-management-modal-title" title={title} description={description} onRequestClose={onClose}>
        {(state.kind === 'PUBLICATION_FORM' || (state.kind === 'CONTENT_FORM' && !state.content && state.youtubeVideo.trim())) && channelNotice}
        {state.kind === 'CONTENT_FORM' && <form className="project-form youtube-management-form" onSubmit={event => { event.preventDefault(); onSubmitContent(); }} noValidate>
            <label>
                <span>콘텐츠 제목 <em>필수</em></span>
                <input
                    id="video-content-title"
                    required
                    data-autofocus
                    value={state.title}
                    maxLength={150}
                    aria-invalid={Boolean(state.fieldErrors.title)}
                    aria-describedby={state.fieldErrors.title ? 'video-content-title-error' : undefined}
                    onChange={event => onChange({ ...state, title: event.target.value, fieldErrors: { ...state.fieldErrors, title: undefined }, error: null })}
                />
                {state.fieldErrors.title && <small id="video-content-title-error" role="alert">{state.fieldErrors.title}</small>}
            </label>
            <ProjectChoiceField name="video-content-type" legend="콘텐츠 유형" value={state.videoType} options={[{ value: 'LONG', label: '롱폼' }, { value: 'SHORTS', label: '쇼츠' }]} onChange={value => onChange({ ...state, videoType: value as ProjectVideoType, error: null })} />
            {!state.content && <section className="youtube-initial-publication" aria-labelledby="initial-publication-title">
                <div>
                    <h3 id="initial-publication-title">YouTube 동영상 연결 <em>선택</em></h3>
                    <p>이미 YouTube에 올린 동영상이 있다면 URL 또는 영상 ID를 입력하세요. 비워 두면 콘텐츠만 저장됩니다.</p>
                </div>
                <label>
                    <span>YouTube URL 또는 영상 ID <em>선택</em></span>
                    <input value={state.youtubeVideo} placeholder="YouTube URL 또는 11자리 영상 ID" aria-invalid={Boolean(state.fieldErrors.youtubeVideo)} aria-describedby={state.fieldErrors.youtubeVideo ? 'initial-youtube-video-error' : undefined} onChange={event => onChange({ ...state, youtubeVideo: event.target.value, duplicateLocation: null, fieldErrors: { ...state.fieldErrors, youtubeVideo: undefined }, error: null })} />
                    {state.fieldErrors.youtubeVideo && <small id="initial-youtube-video-error" role="alert">{state.fieldErrors.youtubeVideo}</small>}
                </label>
                {state.youtubeVideo.trim() && <div className="youtube-initial-publication__details">
                    <label>
                        <span>게시 채널 <em>필수</em></span>
                        <select required value={selectedChannelId ?? ''} aria-invalid={Boolean(state.fieldErrors.channelId)} aria-describedby={state.fieldErrors.channelId ? 'initial-channel-error' : undefined} onChange={event => onChange({ ...state, channelId: event.target.value, fieldErrors: { ...state.fieldErrors, channelId: undefined }, error: null })}>
                            {selectedChannelId === null && <option value="" disabled>채널 선택</option>}
                            {channels.map(channel => <option key={channel.channelId} value={channel.channelId}>{channel.name}</option>)}
                        </select>
                        {state.fieldErrors.channelId && <small id="initial-channel-error" role="alert">{state.fieldErrors.channelId}</small>}
                    </label>
                    <label>
                        <span>실제 게시 일시 <em>선택</em></span>
                        <input type="datetime-local" value={state.publishedAt} aria-invalid={Boolean(state.fieldErrors.publishedAt)} aria-describedby={state.fieldErrors.publishedAt ? 'initial-published-at-error' : undefined} onChange={event => onChange({ ...state, publishedAt: event.target.value, fieldErrors: { ...state.fieldErrors, publishedAt: undefined }, error: null })} />
                        {state.fieldErrors.publishedAt && <small id="initial-published-at-error" role="alert">{state.fieldErrors.publishedAt}</small>}
                    </label>
                </div>}
            </section>}
            {state.duplicateLocation && <DuplicateYouTubeVideoNotice duplicate={state.duplicateLocation} onOpen={onOpenDuplicateLocation} />}
            {state.error && <FeedbackMessage type="error" message={state.error} />}
            <ProjectModalActions onCancel={onClose} submitLabel={state.content ? '저장' : state.youtubeVideo.trim() ? '콘텐츠와 동영상 추가' : '콘텐츠 추가'} submitting={submitting} submitDisabled={!state.content && Boolean(state.youtubeVideo.trim()) && selectedChannelId === null} />
        </form>}

        {state.kind === 'PUBLICATION_FORM' && (() => {
            const current = state.publication && state.publication.lifecycleStatus !== 'CURRENT' ? undefined : state.content.publications.find(item => item.publicationId !== state.publication?.publicationId && item.channelId === selectedChannelId && item.lifecycleStatus === 'CURRENT');
            return <form className="project-form youtube-management-form" onSubmit={event => { event.preventDefault(); onSubmitPublication(); }} noValidate>
                {!state.publication && <label>
                    <span>YouTube URL 또는 영상 ID <em>필수</em></span>
                    <input required data-autofocus value={state.youtubeVideo} placeholder="YouTube URL 또는 11자리 영상 ID" aria-invalid={Boolean(state.fieldErrors.youtubeVideo)} aria-describedby={state.fieldErrors.youtubeVideo ? 'publication-video-error' : undefined} onChange={event => onChange({ ...state, youtubeVideo: event.target.value, duplicateLocation: null, fieldErrors: { ...state.fieldErrors, youtubeVideo: undefined }, error: null })} />
                    {state.fieldErrors.youtubeVideo && <small id="publication-video-error" role="alert">{state.fieldErrors.youtubeVideo}</small>}
                </label>}
                <label>
                    <span>게시 채널 <em>필수</em></span>
                    <select required value={selectedChannelId ?? ''} disabled={Boolean(state.publication && state.publication.lifecycleStatus !== 'CURRENT')} aria-invalid={Boolean(state.fieldErrors.channelId)} aria-describedby={state.fieldErrors.channelId ? 'publication-channel-error' : undefined} onChange={event => onChange({ ...state, channelId: event.target.value, fieldErrors: { ...state.fieldErrors, channelId: undefined }, error: null })}>
                        {selectedChannelId === null && <option value="" disabled>채널 선택</option>}
                        {state.publication && !channels.some(channel => channel.channelId === state.publication?.channelId) && <option value={state.publication.channelId}>{state.publication.channelName}</option>}
                        {channels.map(channel => <option key={channel.channelId} value={channel.channelId}>{channel.name}</option>)}
                    </select>
                    {state.fieldErrors.channelId && <small id="publication-channel-error" role="alert">{state.fieldErrors.channelId}</small>}
                </label>
                <label>
                    <span>실제 게시 일시 <em>선택</em></span>
                    <input type="datetime-local" value={state.publishedAt} aria-invalid={Boolean(state.fieldErrors.publishedAt)} aria-describedby={state.fieldErrors.publishedAt ? 'publication-published-at-error' : undefined} onChange={event => onChange({ ...state, publishedAt: event.target.value, fieldErrors: { ...state.fieldErrors, publishedAt: undefined }, error: null })} />
                    {state.fieldErrors.publishedAt && <small id="publication-published-at-error" role="alert">{state.fieldErrors.publishedAt}</small>}
                </label>
                {current && <p className="youtube-replacement-notice"><strong>{current.channelName}</strong>의 게시 중 동영상 {current.youtubeVideoId}을 대체합니다. 기존 성과와 상태 이력은 보존됩니다.</p>}
                {state.duplicateLocation && <DuplicateYouTubeVideoNotice duplicate={state.duplicateLocation} onOpen={onOpenDuplicateLocation} />}
                {state.error && <FeedbackMessage type="error" message={state.error} />}
                <ProjectModalActions onCancel={onClose} submitLabel={state.publication ? '저장' : '등록'} submitting={submitting} submitDisabled={selectedChannelId === null} />
            </form>;
        })()}

        {state.kind === 'CONNECTIONS' && <div className="youtube-connection-manager" aria-busy={state.loading}>
            <h3>현재 연결된 프로젝트</h3>
            {state.connectedProjects.length > 0
                ? <ConnectionProjectList items={state.connectedProjects} disabled={submitting || state.loading} readOnly={state.readOnly} onMutate={onMutateConnection} />
                : !state.loading && !state.error && <p className="youtube-connection-empty">조회할 수 있는 연결 프로젝트가 없습니다.</p>}
            {!state.readOnly && <>
                <h3>연결할 프로젝트</h3>
                <form className="youtube-connection-search" onSubmit={event => { event.preventDefault(); if (!submitting) onSearchConnections(state.keyword); }}>
                    <input data-autofocus aria-label="연결할 프로젝트 이름 검색" value={state.keyword} placeholder="프로젝트 이름 검색" onChange={event => {
                        const keyword = event.target.value;
                        onChange(current => current?.kind === 'CONNECTIONS' ? { ...current, keyword } : current);
                    }} />
                    <button className="project-button" type="submit" disabled={submitting}>검색</button>
                </form>
                {!state.loading && !state.error && (state.candidates.length > 0
                    ? <ConnectionProjectList items={state.candidates} disabled={submitting} onMutate={onMutateConnection} />
                    : <p className="youtube-connection-empty">{state.appliedKeyword.trim() ? '검색 결과가 없습니다.' : '추가로 연결할 수 있는 프로젝트가 없습니다.'}</p>)}
                {!state.loading && state.totalPages > 1 && <nav className="project-pagination" aria-label="연결 후보 페이지">
                    <button className="project-button" type="button" disabled={submitting || state.page <= 1} onClick={() => onSearchConnections(state.appliedKeyword, state.page - 1)}>이전</button>
                    <span>{state.page} / {state.totalPages}</span>
                    <button className="project-button" type="button" disabled={submitting || state.page >= state.totalPages} onClick={() => onSearchConnections(state.appliedKeyword, state.page + 1)}>다음</button>
                </nav>}
            </>}
            {state.loading && <p role="status">프로젝트를 불러오는 중...</p>}
            {state.error && <FeedbackMessage type="error" message={state.error} />}
            <ProjectModalActions onCancel={onClose} cancelLabel="닫기" />
        </div>}

        {state.kind === 'PRIMARY_FORM' && <form className="project-form youtube-management-form" onSubmit={event => { event.preventDefault(); onSubmitPrimary(); }}>
            <label><span>새 대표 프로젝트 <em>필수</em></span><select required data-autofocus value={state.projectId} onChange={event => onChange({ ...state, projectId: event.target.value, error: null })}><option value="">선택</option>{state.candidates.map(candidate => <option key={candidate.projectId} value={candidate.projectId}>{candidate.title} · {candidate.projectGroupName ?? '그룹 없음'}</option>)}</select></label>
            {state.candidates.length === 0 && <p className="youtube-helper-text">변경할 수 있는 활성 연결 프로젝트가 없습니다. 먼저 `연결 관리`에서 프로젝트를 연결해 주세요.</p>}
            <ProjectChoiceField name="primary-change-reason" legend="변경 사유" value={state.reasonType} options={Object.entries(PRIMARY_REASON_LABEL).map(([value, label]) => ({ value, label }))} onChange={value => onChange({ ...state, reasonType: value as PrimaryProjectChangeReasonType, error: null })} />
            <label><span>사유 메모 <em>선택</em></span><textarea value={state.reason} maxLength={255} rows={3} onChange={event => onChange({ ...state, reason: event.target.value, error: null })} /></label>
            {state.error && <FeedbackMessage type="error" message={state.error} />}
            <ProjectModalActions onCancel={onClose} submitLabel="변경" submitting={submitting} submittingLabel="변경 중…" submitDisabled={!state.projectId} />
        </form>}

        {state.kind === 'CONTENT_DELETE' && <div className="youtube-content-deletion">
            <strong>{state.content.title}</strong>
            <p>연결된 YouTube 동영상이 없어 완전히 삭제할 수 있습니다. 삭제한 콘텐츠와 대표 프로젝트 변경 이력은 복구할 수 없습니다.</p>
            {state.error && <FeedbackMessage type="error" message={state.error} />}
            <ProjectModalActions onCancel={onClose} submitLabel="콘텐츠 삭제" submitting={submitting} submittingLabel="삭제 중…" submitVariant="danger" onSubmit={onSubmitContentDeletion} />
        </div>}

        {state.kind === 'CONTENT_HISTORY' && <div className="youtube-history-list">{state.content.primaryProjectHistory.length === 0 ? <p>변경 이력이 없습니다.</p> : <ol>{[...state.content.primaryProjectHistory].reverse().map((history, index) => <li key={`${history.changedAt}-${index}`}><strong>{PRIMARY_REASON_LABEL[history.reasonType]}</strong><span>{history.fromProjectName ?? '없음'} → {history.toProjectName}</span><small>{history.fromProjectGroupName ?? '그룹 없음'} → {history.toProjectGroupName ?? '그룹 없음'} · {history.reason ?? '메모 없음'} · {history.changedByName} · {new Date(history.changedAt).toLocaleString('ko-KR')}</small></li>)}</ol>}<ProjectModalActions onCancel={onClose} cancelLabel="닫기" /></div>}

        {state.kind === 'PUBLICATION_HISTORY' && <div className="youtube-history-list">{state.publication.statusHistory.length === 0 ? <p>변경 이력이 없습니다.</p> : <ol>{[...state.publication.statusHistory].reverse().map((history, index) => <li key={`${history.changedAt}-${index}`}><strong>{history.fromStatus ? PUBLICATION_STATUS_LABEL[history.fromStatus] : '등록'} → {PUBLICATION_STATUS_LABEL[history.toStatus]}</strong><span>{history.toRemovalReason && (history.toRemovalReason === 'INCORRECT' ? '잘못 연결됨' : '운영 종료')}{history.toRemovalReason && history.reason && ' · '}{history.reason ?? (history.toRemovalReason ? '' : '사유 없음')}</span><small>{history.changedByName} · {new Date(history.changedAt).toLocaleString('ko-KR')}{history.relatedPublicationId ? ` · 관련 동영상 #${history.relatedPublicationId}` : ''}</small></li>)}</ol>}<ProjectModalActions onCancel={onClose} cancelLabel="닫기" /></div>}
    </ModalDialog>;
}

type ProjectModalActionsProps = {
    onCancel: () => void;
    onSubmit?: () => void;
    cancelLabel?: string;
    submitLabel?: string;
    submitting?: boolean;
    submittingLabel?: string;
    submitDisabled?: boolean;
    submitVariant?: 'primary' | 'danger';
};

/** 프로젝트 영역 모달의 취소·확정 버튼 순서와 공통 디자인을 한 곳에서 유지합니다. */
function ProjectModalActions({ onCancel, onSubmit, cancelLabel = '취소', submitLabel, submitting = false, submittingLabel = '저장 중…', submitDisabled = false, submitVariant = 'primary' }: ProjectModalActionsProps) {
    return (
        <div className="project-form__actions">
            <button type="button" className="project-button" disabled={submitting} onClick={onCancel}>{cancelLabel}</button>
            {submitLabel && <button type={onSubmit ? 'button' : 'submit'} className={`project-button project-button--${submitVariant}`} disabled={submitting || submitDisabled} onClick={onSubmit}>{submitting ? submittingLabel : submitLabel}</button>}
        </div>
    );
}

type ProjectChoice = {
    value: string;
    label: string;
    danger?: boolean;
};

/** 고정된 소수 선택지를 한눈에 비교할 수 있는 라디오 카드 그룹으로 표시합니다. */
function ProjectChoiceField({ name, legend, value, options, error, disabled, onChange }: { disabled?: boolean; name: string; legend: string; value: string; options: ProjectChoice[]; error?: string; onChange: (value: string) => void }) {
    const errorId = `${name}-error`;

    return (
        <fieldset
            className="project-choice-group"
            aria-invalid={Boolean(error)}
            aria-describedby={error ? errorId : undefined}
        >
            <legend>{legend} <em>필수</em></legend>
            <div className="project-choice-options">
                {options.map(option => (
                    <label
                        key={option.value}
                        className={[
                            'project-choice-option',
                            option.danger ? 'project-choice-option--danger' : ''
                        ].filter(Boolean).join(' ')}
                    >
                        <input
                            type="radio"
                            disabled={disabled}
                            required
                            name={name}
                            value={option.value}
                            checked={value === option.value}
                            onChange={event => onChange(event.target.value)}
                        />
                        <span>{option.label}</span>
                    </label>
                ))}
            </div>
            {error && <small id={errorId} role="alert">{error}</small>}
        </fieldset>
    );
}

/** 생성과 수정에서 동일한 순서와 모바일 조작감을 공유하는 폼입니다. */
function ProjectForm({ formRef, values, errors, channels, groups, edit, admin, submitting, onChange, onSubmit, onCancel }: { formRef: React.RefObject<HTMLFormElement | null>; values: FormValues; errors: Errors; channels: WorkspaceChannelListItem[]; groups: import('../api/rest/projects').GroupOption[]; edit: boolean; admin: boolean; submitting: boolean; onChange: (field: keyof FormValues, value: string) => void; onSubmit: (event: React.SubmitEvent<HTMLFormElement>) => void; onCancel: () => void }) {
    const statusOptions = Object.entries(STATUS_LABEL)
        .filter(([status]) => status === 'PLANNING' || status === 'EDITING')
        .map(([status, label]) => ({
            value: status,
            label: status === 'CANCELLED' ? '제작 취소' : label,
            danger: status === 'CANCELLED'
        }));

    return (
        <form ref={formRef} className="project-form" onSubmit={onSubmit} aria-busy={submitting} noValidate>
            {errors.form && <div data-form-error tabIndex={-1}><FeedbackMessage type="error" message={errors.form} /></div>}
            {/* 제목과 내용은 자유 입력값이므로 기존 텍스트 필드를 유지합니다. */}
            <label>
                <span>프로젝트 제목 <em>필수</em></span>
                <input disabled={submitting} data-autofocus value={values.title} maxLength={150} required aria-invalid={Boolean(errors.title)} aria-describedby={errors.title ? 'project-title-error' : undefined} onChange={event => onChange('title', event.target.value)} />
                {errors.title && <small id="project-title-error" role="alert">{errors.title}</small>}
            </label>
            <label>
                <span>내용 <em>선택</em></span>
                <textarea disabled={submitting} value={values.content} maxLength={2000} rows={4} aria-invalid={Boolean(errors.content)} aria-describedby={errors.content ? 'project-content-error' : undefined} onChange={event => onChange('content', event.target.value)} />
                {errors.content && <small id="project-content-error" role="alert">{errors.content}</small>}
            </label>

            {/* 채널은 증가 가능한 자원이고 영상 유형은 고정 선택지이므로 조작 방식을 구분합니다. */}
            <label>
                <span>채널 <em>필수</em></span>
                <select disabled={submitting} value={values.channelId} required aria-invalid={Boolean(errors.channelId)} aria-describedby={errors.channelId ? 'project-channel-id-error' : undefined} onChange={event => onChange('channelId', event.target.value)}>
                    <option value="">선택</option>
                    {channels.map(item => <option key={item.channelId} value={item.channelId}>{item.name}</option>)}
                </select>
                {errors.channelId && <small id="project-channel-id-error" role="alert">{errors.channelId}</small>}
            </label>
            <ProjectChoiceField
                name="project-video-type"
                disabled={submitting}
                legend="기본 콘텐츠 유형"
                value={values.videoType}
                options={[
                    { value: 'LONG', label: '롱폼' },
                    { value: 'SHORTS', label: '쇼츠' }
                ]}
                error={errors.videoType}
                onChange={value => onChange('videoType', value)}
            />

            {/* 상태 변경은 상세 정보 탭에서 처리하고 생성 시에만 초기 상태 두 개를 제공합니다. */}
            {!edit && <ProjectChoiceField
                name="project-status"
                disabled={submitting}
                error={errors.status}
                legend="프로젝트 상태"
                value={values.status}
                options={statusOptions}
                onChange={value => onChange('status', value)}
            />}
            {admin && (
                <label>
                    <span>프로젝트 그룹 <em>선택</em></span>
                    <select disabled={submitting} value={values.projectGroupId} aria-invalid={Boolean(errors.projectGroupId)} aria-describedby={errors.projectGroupId ? 'project-group-id-error' : undefined} onChange={event => onChange('projectGroupId', event.target.value)}>
                        <option value="">그룹 없음</option>
                        {groups.map(item => <option key={item.projectGroupId} value={item.projectGroupId}>{item.name}</option>)}
                    </select>
                    {errors.projectGroupId && <small id="project-group-id-error" role="alert">{errors.projectGroupId}</small>}
                </label>
            )}

            {/* 일정 입력은 관련성이 높은 두 날짜를 같은 행에 유지합니다. */}
            <div className="project-form__columns">
                <label>
                    <span>마감일 <em>선택</em></span>
                    <input disabled={submitting} type="date" value={values.dueDate} aria-invalid={Boolean(errors.dueDate)} aria-describedby={errors.dueDate ? 'project-due-date-error' : undefined} onChange={event => onChange('dueDate', event.target.value)} />
                    {errors.dueDate && <small id="project-due-date-error" role="alert">{errors.dueDate}</small>}
                </label>
                <label>
                    <span>업로드 예정일 <em>선택</em></span>
                    <input disabled={submitting} type="date" value={values.plannedUploadDate} aria-invalid={Boolean(errors.plannedUploadDate)} aria-describedby={errors.plannedUploadDate ? 'project-planned-upload-date-error' : undefined} onChange={event => onChange('plannedUploadDate', event.target.value)} />
                    {errors.plannedUploadDate && <small id="project-planned-upload-date-error" role="alert">{errors.plannedUploadDate}</small>}
                </label>
            </div>
            <div className="project-form__actions">
                <button type="button" className="project-button" disabled={submitting} onClick={onCancel}>취소</button>
                <button className="project-button project-button--primary" disabled={submitting || !channels.length}>{submitting ? '저장 중...' : '저장'}</button>
            </div>
        </form>
    );
}

export default ProjectsPage;
