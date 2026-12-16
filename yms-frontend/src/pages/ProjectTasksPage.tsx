import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, type FormEvent } from 'react';
import { Link, useBlocker, useLocation, useNavigationType, useParams, useSearchParams } from 'react-router';

import { isRetryableReadError, toApiFailureResponse } from '../api/errors';
import type { ApiFailureResponse, ApiResponse } from '../api/types';
import { resolveProjectAccess } from '../api/projects/projectAccess';
import { getProjectMemberId, readProject, subscribeProjectChanges } from '../api/projects/projectStore';
import {
    changeProjectTaskStatus,
    createProjectTask,
    deleteProjectTask,
    getProjectTask,
    getProjectTaskHistories,
    getProjectTasks,
    restoreProjectTask,
    updateProjectTask,
    type ProjectTaskRequestContext
} from '../api/projects/projectTasks';
import { getWorkspaceProject, updateWorkspaceProjectStatus } from '../api/projects/projects';
import { getWorkspaceTaskTypes } from '../api/workspaces/taskTypes';
import CompositionSafeSearchInput from '../components/common/CompositionSafeSearchInput';
import FeedbackMessage, { type FeedbackMessageType } from '../components/common/FeedbackMessage';
import FilterCard from '../components/common/FilterCard';
import ModalDialog from '../components/common/ModalDialog';
import ProjectDetailHeader from '../components/projects/ProjectDetailHeader';
import { useAuth } from '../contexts/AuthContext';
import { useWorkspace } from '../hooks/useWorkspace';
import { useWorkspaceAdminLoss } from '../hooks/useWorkspaceAdminLoss';
import { shouldFocusNotificationTarget } from '../navigation/notificationNavigationHistory';
import { projectListDestination, readProjectListState } from '../navigation/projectListHistory';
import { isConfirmedNavigation, navigateAfterConfirmation, registerUnsavedChangesGuard } from '../navigation/unsavedChangesGuard';
import type { ProjectDetailResponse } from '../types/project';
import type { ProjectTask, ProjectTaskHistory, SaveProjectTaskRequest, TaskStatus } from '../types/projectTask';
import type { WorkspaceTaskType } from '../types/workspaceSettings';
import { formatMoney, normalizeEditableMoneyInput, toEditableMoneyValue } from '../utils/decimal';
import './ProjectGroupPage.css';
import './ProjectsPage.css';
import './ProjectTasksPage.css';

type Feedback = { type: FeedbackMessageType; message: string };
type TaskForm = SaveProjectTaskRequest & { taskId: number | null; expectedVersion: number | null };
type TaskDialog =
    | { kind: 'form'; form: TaskForm }
    | { kind: 'history'; task: ProjectTask; response?: ApiResponse<ProjectTaskHistory[]> }
    | { kind: 'reject' | 'delete'; task: ProjectTask }
    | { kind: 'upload' };

const STATUS_LABELS: Record<TaskStatus, string> = {
    WAITING: '대기',
    PROGRESS: '진행 중',
    REVIEW: '검토 중',
    COMPLETED: '완료'
};
const TASK_STATUS_ORDER: readonly TaskStatus[] = ['WAITING', 'PROGRESS', 'REVIEW', 'COMPLETED'];
const STATUS_ACTIONS: Record<TaskStatus, { label: string; next: TaskStatus }> = {
    WAITING: { label: '작업 시작', next: 'PROGRESS' },
    PROGRESS: { label: '검토 요청', next: 'REVIEW' },
    REVIEW: { label: '완료 승인', next: 'COMPLETED' },
    COMPLETED: { label: '완료 취소', next: 'REVIEW' }
};
const HISTORY_LABELS: Record<ProjectTaskHistory['eventType'], string> = {
    CREATED: '생성',
    UPDATED: '정보 수정',
    STATUS_CHANGED: '상태 변경',
    REJECTED: '반려',
    DELETED: '삭제',
    RESTORED: '복원'
};

/** 빈 작업 폼을 현재 선택 가능한 종류와 담당자 기준으로 초기화합니다. */
function createEmptyForm(taskTypeId = 0, assigneeProjectMemberId = 0): TaskForm {
    return { taskId: null, expectedVersion: null, taskTypeId, assigneeProjectMemberId, content: '', startDate: '', endDate: '', workerAmount: '0' };
}

/** 날짜 한 개 또는 범위를 목록 카드에 같은 규칙으로 표시합니다. */
function formatSchedule(startDate: string | null, endDate: string | null): string {
    if (startDate && endDate) return startDate === endDate ? startDate : `${startDate} ~ ${endDate}`;
    return startDate ?? endDate ?? '일정 미정';
}

/** 작업 카드와 변경 이력에서 동일한 색상과 표시명으로 상태를 보여줍니다. */
function TaskStatusBadge({ status }: { status: TaskStatus }) {
    return <span className={`task-status task-status--${status.toLowerCase()}`}>{STATUS_LABELS[status]}</span>;
}

/** 네 단계 전체에서 실제 상태 이동 구간과 방향만 강조해 이력의 맥락을 보여줍니다. */
function TaskStatusHistoryFlow({ fromStatus, toStatus }: { fromStatus: TaskStatus | null; toStatus: TaskStatus }) {
    const fromIndex = fromStatus ? TASK_STATUS_ORDER.indexOf(fromStatus) : -1;
    const toIndex = TASK_STATUS_ORDER.indexOf(toStatus);
    const accessibleLabel = fromStatus
        ? `${STATUS_LABELS[fromStatus]}에서 ${STATUS_LABELS[toStatus]}로 이동`
        : `최초 상태 ${STATUS_LABELS[toStatus]}`;

    return <div className="project-task-history__transition">
        {!fromStatus && <small>최초 상태</small>}
        <div className="project-task-history__status-flow" role="img" aria-label={accessibleLabel}>
            {TASK_STATUS_ORDER.map((status, index) => {
                const relevant = index === fromIndex || index === toIndex;
                const connectorActive = fromStatus !== null
                    && index < TASK_STATUS_ORDER.length - 1
                    && index === Math.min(fromIndex, toIndex);
                const direction = connectorActive && fromIndex > toIndex ? 'backward' : 'forward';

                return <span className="project-task-history__status-step" key={status} aria-hidden="true">
                    <span className={`task-status${relevant ? ` task-status--${status.toLowerCase()}` : ' task-status--muted'}`}>{STATUS_LABELS[status]}</span>
                    {index < TASK_STATUS_ORDER.length - 1 && <span className={`project-task-history__connector${connectorActive ? ` project-task-history__connector--active project-task-history__connector--${direction}` : ''}`} />}
                </span>;
            })}
        </div>
    </div>;
}

/** 사용자·제작팀 상태를 작업 API의 명시적인 요청 문맥으로 변환합니다. */
function createContext(userId: number, userName: string, workspaceRole: ProjectTaskRequestContext['workspaceRole']): ProjectTaskRequestContext {
    return { userId, userName, workspaceRole };
}

/** 일반 목록 페이지로 이동할 때 필터는 보존하고 직접 진입용 작업 ID와 기본 페이지는 생략합니다. */
function taskPageQuery(params: URLSearchParams, page: number) {
    const next = new URLSearchParams(params);
    next.delete('taskId');
    if (page > 1) next.set('page', String(page));
    else next.delete('page');
    return next;
}

/** 프로젝트 작업 목록·상태·삭제 이력을 별도 탭에서 관리합니다. */
function ProjectTasksPage() {
    const { projectId: rawProjectId } = useParams();
    const projectId = Number(rawProjectId);
    const location = useLocation();
    const navigationType = useNavigationType();
    const { user } = useAuth();
    const { currentWorkspace } = useWorkspace();
    const [searchParams, setSearchParams] = useSearchParams();
    const [project, setProject] = useState<ProjectDetailResponse | null>(null);
    const [taskTypes, setTaskTypes] = useState<WorkspaceTaskType[]>([]);
    const [taskList, setTaskList] = useState<{ locationKey: string; items: ProjectTask[] } | null>(null);
    const tasks = taskList?.items ?? [];
    const [loading, setLoading] = useState(true);
    const [readAttempt, setReadAttempt] = useState(0);
    const [projectError, setProjectError] = useState<ApiFailureResponse | null>(null);
    const [directTaskError, setDirectTaskError] = useState<ApiFailureResponse | null>(null);
    const [listState, setListState] = useState<'loading' | 'refreshing' | ApiFailureResponse | null>('loading');
    const [submitting, setSubmitting] = useState(false);
    const [feedback, setFeedback] = useState<Feedback | null>(null);
    const [page, setPage] = useState(1);
    const [totalPages, setTotalPages] = useState(1);
    const [deletedCount, setDeletedCount] = useState<number | null>(null);
    // 작업 관련 모달은 동시에 하나만 열어 포커스와 본문 스크롤 잠금을 한 곳에서 관리합니다.
    const [dialog, setDialog] = useState<TaskDialog | null>(null);
    const form = dialog?.kind === 'form' ? dialog.form : null;
    const historyDialog = dialog?.kind === 'history' ? dialog : null;
    const rejectionTask = dialog?.kind === 'reject' ? dialog.task : null;
    const deletionTask = dialog?.kind === 'delete' ? dialog.task : null;
    const initialFormRef = useRef<TaskForm | null>(null);
    const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
    const [rejectionReason, setRejectionReason] = useState('');
    const [rejectionReasonError, setRejectionReasonError] = useState('');
    const [dueDateConfirmationOpen, setDueDateConfirmationOpen] = useState(false);
    const latestTaskRequestIdRef = useRef(0);
    const mutationScope = useRef(0);
    const displayedAnchorRef = useRef<string | null>(null);
    const removedRow = useRef<{ page: number; index: number; items: ProjectTask[] } | null>(null);
    const listHeading = useRef<HTMLHeadingElement>(null);
    const taskFormRef = useRef<HTMLFormElement>(null);
    const dueDateBackRef = useRef<HTMLButtonElement>(null);

    const context = useMemo(() => user && currentWorkspace
        ? createContext(user.userId, user.name, currentWorkspace.myRole)
        : null, [currentWorkspace, user]);
    const activeMembers = useMemo(() => project?.members.filter(member => member.active && member.permission === 'EDIT') ?? [], [project]);
    // 참여 종료나 VIEW 변경 시 브라우저가 남은 첫 담당자를 실제 선택한 것처럼 표시하지 않게 합니다.
    const assigneeUnavailable = form !== null && !activeMembers.some(member =>
        getProjectMemberId(projectId, member.workspaceMemberId) === form.assigneeProjectMemberId);
    /** 작업 추가 UI도 API와 같은 Workspace 역할·Project 참여 권한으로 노출 여부를 판정합니다. */
    const canManageTasks = useMemo(() => {
        if (!project || !user || !currentWorkspace || project.archivedAt) return false;
        if (currentWorkspace.myRole !== 'MEMBER') return true;
        return project.members.some(member => (
            member.userId === user.userId
            && member.active
            && member.permission === 'EDIT'
        ));
    }, [currentWorkspace, project, user]);
    const formDirty = form !== null && JSON.stringify(form) !== JSON.stringify(initialFormRef.current);
    const savingForm = form !== null && submitting;
    const directTaskId = Number(searchParams.get('taskId')) || null;
    const requestedPage = Math.max(1, Number(searchParams.get('page')) || 1);
    const deletedOpen = searchParams.get('deletedState') === 'DELETED';
    const projectScope = `${user?.userId}:${currentWorkspace?.workspaceId}:${projectId}`;
    const previousScope = useRef(projectScope);

    // 저장 실패로 입력이 다시 활성화되거나 마감일 확인에서 돌아오면 첫 오류부터 수정하게 합니다.
    useLayoutEffect(() => {
        if (savingForm) return;
        if (dueDateConfirmationOpen) {
            dueDateBackRef.current?.focus();
            return;
        }
        const target = taskFormRef.current?.querySelector<HTMLElement>('[aria-invalid="true"], [data-form-error], button[type="submit"]');
        target?.focus();
        // 좁은 모달에서는 입력 아래의 오류 문구까지 함께 보이도록 라벨 전체를 맞춥니다.
        target?.closest('label')?.scrollIntoView({ block: 'nearest' });
    }, [dueDateConfirmationOpen, savingForm]);

    /** 입력과 마감일 확인 단계는 같은 폼을 공유합니다. */
    function setForm(value: TaskForm) {
        setDialog({ kind: 'form', form: value });
    }

    /** 모달을 닫고 이전 작업의 입력·비교 기준과 확인 단계를 함께 초기화합니다. */
    const resetTaskDialog = useCallback(() => {
        // 삭제·복원이 끝나고 목록 갱신을 기다리던 경우에만 포커스 복귀와 버튼 잠금을 함께 해제합니다.
        if (removedRow.current) {
            removedRow.current = null;
            setSubmitting(false);
        }
        setDialog(null);
        initialFormRef.current = null;
        setDueDateConfirmationOpen(false);
        setRejectionReason('');
        setRejectionReasonError('');
    }, []);

    // 역할 변경으로 목록을 다시 읽더라도 같은 화면의 EDIT 저장 결과는 한 번만 처리합니다.
    useLayoutEffect(() => {
        return () => { mutationScope.current += 1; };
    }, [projectScope, location.key, canManageTasks]);

    /** 변경 전의 작업 금액과 이력이 다시 노출되지 않도록 진행 중인 조회와 변경 결과까지 폐기합니다. */
    const clearTaskAccess = useCallback(() => {
        mutationScope.current += 1;
        resetTaskDialog();
        setSubmitting(false);
        setFeedback(null);
        setTaskList(null);
        setProject(null);
    }, [resetTaskDialog]);

    // 기존 EDIT의 입력과 URL 검색 조건은 유지하되, 수정 권한이 사라진 작업의 대기 요청과 모달은 폐기합니다.
    useLayoutEffect(() => subscribeProjectChanges((before, after, source) => {
        const changed = after ?? before;
        if (source !== 'remote' || !changed || changed.workspaceId !== currentWorkspace?.workspaceId
            || changed.projectId !== projectId) return;
        latestTaskRequestIdRef.current += 1;
        if (!after || after.archivedAt || !user || !resolveProjectAccess(after, user.userId)?.canEdit) {
            clearTaskAccess();
        }
        setLoading(true);
        setReadAttempt(attempt => attempt + 1);
    }), [currentWorkspace?.workspaceId, projectId, clearTaskAccess, user]);

    useWorkspaceAdminLoss(() => {
        // 원격 참여 권한 변경과 강등이 연이어 오면 화면의 이전 EDIT 판정을 재사용할 수 없습니다.
        const latest = currentWorkspace && readProject(currentWorkspace.workspaceId, projectId);
        if (latest && !latest.archivedAt && user && resolveProjectAccess(latest, user.userId)?.canEdit) return;
        latestTaskRequestIdRef.current += 1;
        clearTaskAccess();
        setLoading(true);
    });

    // 브라우저 이력 이동이 확정되면 이전 목록의 작업을 조작할 수 없도록 새 화면을 그리기 전에 닫습니다.
    useLayoutEffect(() => {
        // 같은 프로젝트에서 페이지·필터를 자동 보정할 때는 삭제 후 복귀 위치와 업로드 안내를 유지합니다.
        const sameProject = previousScope.current === projectScope;
        previousScope.current = projectScope;
        if (sameProject && navigationType === 'REPLACE') return;
        resetTaskDialog();
    }, [location.key, navigationType, projectScope, resetTaskDialog]);

    const blocker = useBlocker(() => !isConfirmedNavigation() && (savingForm || formDirty));

    /** 전송된 변경은 폐기할 수 없으므로 저장 응답을 기다리는 동안에는 이력 이동을 취소합니다. */
    useEffect(() => {
        if (blocker.state !== 'blocked') return;
        if (!savingForm && formDirty && window.confirm('저장하지 않은 변경사항이 있습니다. 변경사항을 버리고 이동할까요?')) {
            resetTaskDialog();
            blocker.proceed();
            return;
        }
        blocker.reset();
    }, [blocker, savingForm, formDirty, resetTaskDialog]);

    /** Header·제작팀 전환과 브라우저 새로고침에서도 같은 미저장 변경 보호 규칙을 적용합니다. */
    useEffect(() => {
        if (!formDirty && !savingForm) return;
        const unregister = registerUnsavedChangesGuard(() => !savingForm && window.confirm('저장하지 않은 변경사항이 있습니다. 변경사항을 버리고 이동할까요?'));
        const handleBeforeUnload = (event: BeforeUnloadEvent) => event.preventDefault();
        window.addEventListener('beforeunload', handleBeforeUnload);
        return () => {
            unregister();
            window.removeEventListener('beforeunload', handleBeforeUnload);
        };
    }, [formDirty, savingForm]);

    /** 현재 URL 필터로 작업 목록을 다시 조회하고 anchor가 있으면 해당 페이지를 선택합니다. */
    const refreshTasks = useCallback(async (requestedPage: number, keepCards = false) => {
        if (!currentWorkspace || !context || !Number.isInteger(projectId)) return;
        const requestId = ++latestTaskRequestIdRef.current;
        // 같은 조건으로 상태만 갱신할 때 카드와 페이지 이동 버튼을 유지해 스크롤이 튀지 않게 합니다.
        setListState(keepCards ? 'refreshing' : 'loading');
        const response = await getProjectTasks(currentWorkspace.workspaceId, projectId, {
            keyword: searchParams.get('keyword') ?? '',
            taskTypeId: Number(searchParams.get('taskTypeId')) || null,
            assigneeProjectMemberId: Number(searchParams.get('assigneeProjectMemberId')) || null,
            status: (searchParams.get('status') as TaskStatus | 'ALL' | null) ?? 'ALL',
            mineOnly: searchParams.get('mineOnly') === 'true',
            deletedState: deletedOpen ? 'DELETED' : 'ACTIVE',
            anchorTaskId: Number(searchParams.get('taskId')) || null,
            page: requestedPage,
            size: 20
        }, context).catch(toApiFailureResponse);
        if (requestId !== latestTaskRequestIdRef.current) return;
        if (!response.success) {
            setListState(response);
            setTaskList(null);
            setDeletedCount(null);
            return;
        }
        if (response.data.filtersOverridden) {
            const next = new URLSearchParams(searchParams);
            ['keyword', 'taskTypeId', 'assigneeProjectMemberId', 'status', 'mineOnly'].forEach(name => next.delete(name));
            setSearchParams(next, { replace: true, state: location.state });
            setFeedback({ type: 'info', message: '요청한 작업을 표시하기 위해 작업 필터를 초기화했습니다.' });
            return;
        }
        // 마지막 페이지가 사라지면 서버가 보정한 페이지를 현재 이력에 반영합니다.
        // 직접 진입 시에는 taskId가 페이지보다 우선하므로 원래 주소를 유지합니다.
        if (!searchParams.has('taskId') && response.data.page !== requestedPage) {
            setSearchParams(taskPageQuery(searchParams, response.data.page), { replace: true, state: location.state });
            return;
        }
        setListState(null);
        setTaskList({ locationKey: location.key, items: response.data.items });
        setPage(response.data.page);
        setTotalPages(response.data.totalPages);
        if (deletedOpen) setDeletedCount(response.data.totalCount);
        else {
            const deletedResponse = await getProjectTasks(currentWorkspace.workspaceId, projectId, { deletedState: 'DELETED', page: 1, size: 20 }, context).catch(toApiFailureResponse);
            if (requestId !== latestTaskRequestIdRef.current) return;
            setDeletedCount(deletedResponse.success ? deletedResponse.data.totalCount : null);
        }
    }, [context, currentWorkspace, deletedOpen, location.key, location.state, projectId, searchParams, setSearchParams]);

    /** 검색 조건은 유지한 채 제작팀·프로젝트 변경 또는 명시적 재시도 때 기본 정보를 조회합니다. */
    useEffect(() => {
        if (!currentWorkspace || !context || !Number.isInteger(projectId)) return;
        let cancelled = false;
        async function load() {
            setLoading(true);
            const [projectResponse, typeResponse] = await Promise.all([
                getWorkspaceProject(currentWorkspace!.workspaceId, projectId, context!).catch(toApiFailureResponse),
                getWorkspaceTaskTypes(currentWorkspace!.workspaceId, context!.userId, { activeOnly: false }).catch(toApiFailureResponse)
            ]);
            if (cancelled) return;
            setProject(projectResponse.success ? projectResponse.data : null);
            setTaskTypes(typeResponse.success ? typeResponse.data : []);
            setProjectError(!projectResponse.success ? projectResponse : !typeResponse.success ? typeResponse : null);
            setLoading(false);
        }
        void load();
        return () => { cancelled = true; };
    }, [context, currentWorkspace, projectId, readAttempt]);

    /** taskId 직접 진입만 별도로 조회해 일반 검색 Query 변경이 화면 전체 초기화를 일으키지 않게 합니다. */
    useEffect(() => {
        setDirectTaskError(null);
        if (!currentWorkspace || !context || !directTaskId || !Number.isInteger(projectId)) return;
        let cancelled = false;
        void getProjectTask(currentWorkspace.workspaceId, projectId, directTaskId, context).catch(toApiFailureResponse).then(response => {
            if (cancelled) return;
            if (!response.success) {
                setDirectTaskError(response);
                return;
            }

            const deleted = Boolean(response.data.deletedAt);
            if (deleted !== deletedOpen) {
                setSearchParams(current => {
                    const next = new URLSearchParams(current);
                    if (deleted) next.set('deletedState', 'DELETED');
                    else next.delete('deletedState');
                    return next;
                }, { replace: true, state: location.state });
            }
        });
        return () => { cancelled = true; };
    }, [context, currentWorkspace, deletedOpen, directTaskId, location.state, projectId, readAttempt, setSearchParams]);

    useEffect(() => {
        if (loading || project?.projectId !== projectId || project.workspaceId !== currentWorkspace?.workspaceId) return;
        void refreshTasks(requestedPage);
        return () => { latestTaskRequestIdRef.current += 1; };
    }, [currentWorkspace?.workspaceId, loading, project?.projectId, project?.workspaceId, projectId, refreshTasks, requestedPage]);

    /** 같은 작업을 수정한 경우에도 이전 목록을 건너뛰고 새 URL의 결과가 표시된 뒤 한 번만 이동합니다. */
    useEffect(() => {
        // 뒤로가기로 같은 이력 키에 복귀하면 다시 이동하되 현재 목록의 상태 갱신은 건너뜁니다.
        if (!directTaskId || taskList?.locationKey !== location.key) {
            displayedAnchorRef.current = null;
            return;
        }
        if (displayedAnchorRef.current === location.key || dialog?.kind === 'upload') return;
        const target = document.getElementById(`task-${directTaskId}`);
        if (!target) return;
        displayedAnchorRef.current = location.key;
        // 이력 복귀(POP)와 저장·필터 자동 보정(REPLACE) 후에는 새 카드에서 Tab 탐색을 이어갑니다.
        if (navigationType === 'POP' || navigationType === 'REPLACE' || shouldFocusNotificationTarget(location.state)) {
            target.focus({ preventScroll: true });
        }
        target.scrollIntoView({ behavior: 'smooth', block: 'center' });
    }, [directTaskId, location.key, location.state, navigationType, taskList, dialog?.kind]);

    /** 사용자가 바꾼 작업 조건에는 목록 복귀 조건만 넘기고 이전 알림의 포커스 요청은 제거합니다. */
    function updateTaskQuery(next: URLSearchParams, replace = true) {
        setSearchParams(next, { replace, state: readProjectListState(location.state) });
    }

    /** 필터 하나를 URL에 저장하고 페이지·직접 진입 anchor를 초기화합니다. */
    function setFilter(name: string, value: string) {
        const next = new URLSearchParams(searchParams);
        if (value && value !== 'ALL') next.set(name, value);
        else next.delete(name);
        next.delete('taskId');
        next.delete('page');
        updateTaskQuery(next);
        setPage(1);
    }

    /** 직접 진입 대상에서 벗어나면 작업 ID를 제거하고 실제 목록 페이지를 URL에 남깁니다. */
    function moveToPage(nextPage: number, replace = false) {
        updateTaskQuery(taskPageQuery(searchParams, nextPage), replace);
    }

    /** 새 작업 또는 선택 작업의 값을 모달 폼으로 준비합니다. */
    function openForm(task?: ProjectTask) {
        setFieldErrors({});
        setFeedback(null);
        if (!task) {
            const type = taskTypes.find(item => item.active);
            const member = activeMembers[0];
            const nextForm = createEmptyForm(type?.taskTypeId, member ? getProjectMemberId(projectId, member.workspaceMemberId) : 0);
            initialFormRef.current = nextForm;
            setForm(nextForm);
            return;
        }
        const nextForm = { taskId: task.taskId, expectedVersion: task.version, taskTypeId: task.taskTypeId, assigneeProjectMemberId: task.assigneeProjectMemberId, content: task.content ?? '', startDate: task.startDate ?? '', endDate: task.endDate ?? '', workerAmount: task.workerAmount ? toEditableMoneyValue(task.workerAmount) : '0' };
        initialFormRef.current = nextForm;
        setForm(nextForm);
    }

    /** 변경된 폼을 닫을 때만 폐기 확인을 표시하고 취소하면 입력을 그대로 유지합니다. */
    function closeForm() {
        if (formDirty && !window.confirm('저장하지 않은 변경사항이 있습니다. 입력 내용을 버릴까요?')) return;
        resetTaskDialog();
    }

    /** 금액을 blur 시점에 입력용 문자열로 정규화하되 저장용 소수 자릿수는 노출하지 않습니다. */
    function normalizeAmount() {
        if (!form) return;
        const result = normalizeEditableMoneyInput(form.workerAmount);
        if (result.success) {
            setForm({ ...form, workerAmount: result.value });
            setFieldErrors(current => ({ ...current, workerAmount: '' }));
            return;
        }
        setFieldErrors(current => ({ ...current, workerAmount: result.message }));
    }

    /** 확인을 마친 생성·수정 요청을 실행하고 저장된 카드로 직접 이동합니다. */
    async function persistForm() {
        if (!form || !currentWorkspace || !context || submitting) return;
        if (assigneeUnavailable) {
            setDueDateConfirmationOpen(false);
            return;
        }
        const scope = mutationScope.current;
        setSubmitting(true);
        const response = await (form.taskId === null
            ? createProjectTask(currentWorkspace.workspaceId, projectId, form, context)
            : updateProjectTask(currentWorkspace.workspaceId, projectId, form.taskId, { ...form, expectedVersion: form.expectedVersion! }, context)
        ).catch(toApiFailureResponse);
        setSubmitting(false);
        // 강제 화면 전환이나 제작팀 변경 뒤에는 이전 응답으로 현재 URL과 폼을 덮어쓰지 않습니다.
        if (scope !== mutationScope.current) return;
        if (!response.success) {
            if (response.errorCode === 'TASK_VERSION_CONFLICT') {
                resetTaskDialog();
                setFeedback({ type: 'error', message: '다른 사용자가 먼저 변경했습니다. 최신 내용을 다시 불러왔습니다.' });
                await refreshTasks(page);
                return;
            }
            const errors = Object.fromEntries((response.errors ?? []).map(error => [error.field, error.reason]));
            setFieldErrors(response.errors?.length ? errors : { form: response.message });
            // 확인 모달에서 서버 검증 오류가 발생하면 입력 화면으로 돌아가 해당 필드를 바로 수정하게 합니다.
            setDueDateConfirmationOpen(false);

            return;
        }
        resetTaskDialog();
        const next = new URLSearchParams(searchParams);
        // 저장한 활성 작업의 위치는 이전 목록의 페이지가 아니라 anchor 조회로 결정합니다.
        next.delete('deletedState');
        next.delete('page');
        next.set('taskId', String(response.data.task.taskId));
        // 저장한 카드로 이동하는 한 번의 요청에만 이탈 보호를 해제합니다.
        navigateAfterConfirmation(() => updateTaskQuery(next));
        setFeedback({ type: 'success', message: response.message ?? '작업을 저장했습니다.' });
    }

    /** 날짜 범위 자체를 먼저 검증한 뒤 Project 마감일 초과만 별도 확인 단계로 보냅니다. */
    function submitForm(event: FormEvent) {
        event.preventDefault();
        if (!form || !project || assigneeUnavailable) return;
        if (form.startDate && form.endDate && form.startDate > form.endDate) {
            setDueDateConfirmationOpen(false);
            setFieldErrors(current => ({
                ...current,
                endDate: '시작일은 종료일보다 늦을 수 없습니다.'
            }));
            return;
        }
        if (form.endDate && project.dueDate && form.endDate > project.dueDate) {
            setDueDateConfirmationOpen(true);
            return;
        }
        void persistForm();
    }

    /** 상태 전이 성공 후 마지막 활성 작업이면 Project 업로드 완료 전환을 선택적으로 제안합니다. */
    async function changeStatus(task: ProjectTask, status: TaskStatus, reason?: string) {
        if (!currentWorkspace || !context || submitting || listState) return;
        const scope = mutationScope.current;
        setSubmitting(true);
        const response = await changeProjectTaskStatus(currentWorkspace.workspaceId, projectId, task.taskId, { status, rejectionReason: reason, expectedVersion: task.version }, context).catch(toApiFailureResponse);
        setSubmitting(false);
        // 저장 중 페이지나 필터가 바뀌었다면 이전 조건으로 최신 목록을 덮어쓰지 않습니다.
        if (scope !== mutationScope.current) return;
        if (!response.success) {
            const rejectionError = response.errors?.find(error => error.field === 'rejectionReason');
            if (reason) setRejectionReasonError(rejectionError?.reason ?? response.message);
            else setFeedback({ type: 'error', message: response.message });
            await refreshTasks(page, true);
            return;
        }
        // 삭제 건수 조회가 끝난 뒤 이미 열린 다른 모달을 덮지 않도록 상태 응답과 함께 결정합니다.
        setDialog(response.data.suggestProjectUpload && project ? { kind: 'upload' } : null);
        setRejectionReason('');
        setRejectionReasonError('');
        setFeedback({ type: 'success', message: response.message ?? '상태를 변경했습니다.' });
        await refreshTasks(page, true);
    }

    /** 공백을 제외한 반려 사유를 화면에서 먼저 검증한 뒤 상태 변경을 요청합니다. */
    function submitRejection() {
        if (!rejectionTask) return;
        const reason = rejectionReason.trim();
        if (!reason) {
            setRejectionReasonError('반려 사유를 입력해 주세요.');
            return;
        }
        setRejectionReasonError('');
        void changeStatus(rejectionTask, 'PROGRESS', reason);
    }

    /** 마지막 작업 완료 안내에서 사용자가 선택한 경우에만 Project를 업로드 완료로 전환합니다. */
    async function completeProjectUpload() {
        if (!currentWorkspace || !context || !project || submitting || dialog?.kind !== 'upload') return;
        const scope = mutationScope.current;
        setSubmitting(true);
        const updated = await updateWorkspaceProjectStatus(currentWorkspace.workspaceId, projectId, 'UPLOADED', context)
            .catch(toApiFailureResponse);
        setSubmitting(false);
        if (scope !== mutationScope.current) return;
        setDialog(null);
        if (updated.success) {
            setProject(current => current === project ? updated.data : current);
            setFeedback({ type: 'success', message: '프로젝트를 업로드 완료 상태로 전환했습니다.' });
        } else setFeedback({ type: 'error', message: updated.message });
    }

    // 삭제·복원으로 빠진 카드 자리에는 다음 페이지에서 넘어온 작업도 올 수 있습니다.
    useLayoutEffect(() => {
        const target = removedRow.current;
        if (!target || taskList?.items === target.items) return;
        // 모달을 닫고 작업 버튼의 잠금이 풀린 뒤에만 포커스를 복귀합니다.
        if (deletionTask) {
            setSubmitting(false);
            setDialog(null);
            return;
        }
        removedRow.current = null;
        const next = page === target.page ? taskList?.items[target.index] : undefined;
        const action = next && document.getElementById(`task-${next.taskId}`)
            ?.querySelector<HTMLButtonElement>('.project-task-card__actions button:not(:disabled)');
        (action ?? listHeading.current)?.focus();
    }, [deletionTask, taskList, page]);

    /** 삭제·복원 영향 모달에서 승인한 작업을 최신 version 검증과 함께 반영합니다. */
    async function confirmDeletion(task: ProjectTask) {
        if (!currentWorkspace || !context || submitting) return;
        const scope = mutationScope.current;
        const restoring = Boolean(task.deletedAt);
        const mutate = restoring ? restoreProjectTask : deleteProjectTask;
        setSubmitting(true);
        const response = await mutate(currentWorkspace.workspaceId, projectId, task.taskId,
            { expectedVersion: task.version }, context).catch(toApiFailureResponse);
        if (scope !== mutationScope.current || !response.success) {
            setSubmitting(false);
            if (scope === mutationScope.current && !response.success) {
                setDialog(null);
                setFeedback({ type: 'error', message: response.message });
                await refreshTasks(page, true);
            }
            return;
        }

        setFeedback({ type: 'success', message: response.message ?? (restoring ? '복원했습니다.' : '삭제했습니다.') });
        removedRow.current = { page, index: tasks.findIndex(item => item.taskId === task.taskId), items: tasks };
        // 직접 이동한 작업이 사라졌다면 새로고침으로 반대 목록이 열리지 않도록 주소도 함께 정리합니다.
        if (directTaskId === task.taskId) moveToPage(page, true);
        else await refreshTasks(page, true);
    }

    /** 이력 모달을 먼저 열고, 취소하거나 다른 이력을 연 뒤 도착한 응답은 폐기합니다. */
    async function openHistory(task: ProjectTask) {
        if (!currentWorkspace || !context) return;
        const pending: TaskDialog = { kind: 'history', task };
        setDialog(pending);
        const response = await getProjectTaskHistories(currentWorkspace.workspaceId, projectId, task.taskId, context)
            .catch(toApiFailureResponse);
        setDialog(current => current === pending ? { ...pending, response } : current);
    }

    const retryRead = () => setReadAttempt(attempt => attempt + 1);
    const retryProject = projectError && isRetryableReadError(projectError.errorCode) ? retryRead : undefined;
    if (!Number.isInteger(projectId)) return <section className="project-area-page"><FeedbackMessage type="error" message="올바르지 않은 프로젝트 주소입니다." /><Link {...projectListDestination(location.state)}>프로젝트 목록으로</Link></section>;
    if (loading) return <section className="project-area-page"><p>작업을 불러오는 중입니다.</p></section>;
    if (!project) return <section className="project-area-page"><FeedbackMessage type="error" message={projectError?.message ?? '프로젝트를 확인할 수 없습니다.'} onRetry={retryProject} /><Link {...projectListDestination(location.state)}>프로젝트 목록으로</Link></section>;

    const historyResult = historyDialog?.response;
    const listLoading = listState === 'loading' || listState === 'refreshing';
    const taskActionsPending = submitting || listLoading;
    return (
        <section className="project-area-page project-tasks-page">
            <ProjectDetailHeader projectId={projectId} title={project.title} channelName={project.channelName} ownerName={project.ownerName} status={project.status}>
            {project.archivedAt && <FeedbackMessage type="info" message="보관된 프로젝트의 작업은 조회만 할 수 있습니다." />}
            {projectError && <FeedbackMessage type="error" message={projectError.message} onRetry={retryProject} />}
            {directTaskError && (isRetryableReadError(directTaskError.errorCode)
                ? <FeedbackMessage type="error" message={directTaskError.message} onRetry={retryRead} />
                : <FeedbackMessage type="warning" message="요청한 작업을 확인할 수 없습니다." />)}
            {feedback && <FeedbackMessage type={feedback.type} message={feedback.message} />}

            <details className="project-task-guide">
                <summary>작업 흐름 안내</summary>
                <div className="project-task-guide__body">
                    <ol className="project-task-guide__flow" aria-label="작업 상태 진행 순서">
                        <li><span className="task-status task-status--waiting">대기</span><small>작업 시작</small></li>
                        <li><span className="task-status task-status--progress">진행 중</span><small>검토 요청</small></li>
                        <li><span className="task-status task-status--review">검토 중</span><small>완료 승인</small></li>
                        <li><span className="task-status task-status--completed">완료</span></li>
                    </ol>
                    <ul>
                        <li>검토 중인 작업을 반려하면 사유를 기록하고 진행 중으로 돌아갑니다.</li>
                        <li>완료를 취소하면 검토 중으로 돌아갑니다.</li>
                        <li>작업 정보는 대기와 진행 중 상태에서만 수정할 수 있습니다.</li>
                        <li>표시되는 상태 변경 버튼은 사용자의 권한과 현재 상태에 따라 달라집니다.</li>
                    </ul>
                </div>
            </details>

            <div className="project-tasks-toolbar">
                <h2 ref={listHeading} tabIndex={-1}>작업 관리</h2>
                {canManageTasks && activeMembers.length > 0 && <button type="button" className="primary-button" disabled={taskActionsPending} onClick={() => openForm()}>작업 추가</button>}
            </div>
            <FilterCard label="작업 필터" onReset={() => updateTaskQuery(new URLSearchParams())}>
                <label><span>검색</span><CompositionSafeSearchInput value={searchParams.get('keyword') ?? ''} onValueChange={value => setFilter('keyword', value)} placeholder="종류·내용·담당자 검색" /></label>
                <label><span>작업 종류</span><select aria-label="작업 종류 필터" value={searchParams.get('taskTypeId') ?? ''} onChange={event => setFilter('taskTypeId', event.target.value)}><option value="">전체 작업 종류</option>{taskTypes.map(type => <option key={type.taskTypeId} value={type.taskTypeId}>{type.name}{type.active ? '' : ' (비활성)'}</option>)}</select></label>
                <label><span>담당자</span><select aria-label="담당자 필터" value={searchParams.get('assigneeProjectMemberId') ?? ''} onChange={event => setFilter('assigneeProjectMemberId', event.target.value)}><option value="">전체 담당자</option>{project.members.map(member => <option key={member.workspaceMemberId} value={projectId * 100_000 + member.workspaceMemberId}>{member.name}</option>)}</select></label>
                <label><span>상태</span><select aria-label="상태 필터" value={searchParams.get('status') ?? 'ALL'} onChange={event => setFilter('status', event.target.value)}><option value="ALL">전체 상태</option>{Object.entries(STATUS_LABELS).map(([value, label]) => <option key={value} value={value}>{label}</option>)}</select></label>
                <label><span>내 작업만</span><input type="checkbox" checked={searchParams.get('mineOnly') === 'true'} onChange={event => setFilter('mineOnly', event.target.checked ? 'true' : '')} /></label>
            </FilterCard>

            <div className="project-task-list" aria-busy={listLoading}>
                {listState === 'loading' ? <p role="status">작업을 불러오는 중입니다.</p>
                    : listState && listState !== 'refreshing' ? <FeedbackMessage type="error" message={listState.message} onRetry={isRetryableReadError(listState.errorCode) ? () => void refreshTasks(requestedPage) : undefined} />
                    : tasks.length === 0 ? <div className="projects-empty"><strong>{deletedOpen ? '삭제된 작업이 없습니다.' : '조건에 맞는 작업이 없습니다.'}</strong></div> : tasks.map(task => (
                    <article key={task.taskId} id={`task-${task.taskId}`} tabIndex={-1} className={`project-task-card${task.deletedAt ? ' project-task-card--deleted' : ''}${Number(searchParams.get('taskId')) === task.taskId ? ' project-task-card--anchored' : ''}`}>
                        <div className="project-task-card__main">
                            <div className="project-task-card__title"><TaskStatusBadge status={task.status} /><h2>{task.content || task.taskTypeName}</h2>{task.content && <span className="task-type-chip">{task.taskTypeName}</span>}{task.settled && <span className="task-settled">정산 확정</span>}</div>
                            {task.latestRejectionReason && <p className="project-task-card__rejection">최근 반려 사유: {task.latestRejectionReason}</p>}
                            {task.assigneeIssue !== 'NONE' && <span className="project-task-card__warning">참여 종료 또는 권한 변경으로 담당자 재지정이 필요합니다.</span>}
                            {task.deletedAt && <span className="project-task-card__warning">{task.deletedByName} 님이 {new Date(task.deletedAt).toLocaleString('ko-KR')} 삭제</span>}
                        </div>
                        <dl className="project-task-card__meta"><div><dt>담당자</dt><dd>{task.assigneeName}</dd></div><div><dt>일정</dt><dd>{formatSchedule(task.startDate, task.endDate)}</dd></div><div><dt>지급 예정 금액</dt><dd>{task.workerAmount === undefined ? '확인 권한 없음' : `${formatMoney(task.workerAmount)}원`}</dd></div></dl>
                        <div className="project-task-card__actions">
                            {!task.deletedAt && task.canChangeStatus && (
                                <button
                                    type="button"
                                    aria-disabled={taskActionsPending}
                                    onClick={() => void changeStatus(task, STATUS_ACTIONS[task.status].next)}
                                >
                                    {STATUS_ACTIONS[task.status].label}
                                </button>
                            )}
                            {!task.deletedAt && task.canChangeStatus && task.status === 'REVIEW' && <button type="button" disabled={taskActionsPending} onClick={() => { setDialog({ kind: 'reject', task }); setRejectionReason(''); setRejectionReasonError(''); }}>반려</button>}
                            {task.canEdit && <button type="button" disabled={taskActionsPending} onClick={() => openForm(task)}>수정</button>}
                            <button type="button" disabled={taskActionsPending} onClick={() => void openHistory(task)}>이력</button>
                            {(task.canDelete || task.canRestore) && <button type="button" disabled={taskActionsPending} className="danger-text-button" onClick={() => setDialog({ kind: 'delete', task })}>{task.deletedAt ? '복원' : '삭제'}</button>}
                        </div>
                    </article>
                ))}
            </div>
            {(!listState || listState === 'refreshing') && totalPages > 1 && <nav className="project-task-pagination" aria-label="작업 페이지"><button type="button" disabled={page <= 1} onClick={() => moveToPage(page - 1)}>이전</button><span>{page} / {totalPages}</span><button type="button" disabled={page >= totalPages} onClick={() => moveToPage(page + 1)}>다음</button></nav>}
            <button type="button" className="deleted-task-toggle" onClick={() => setFilter('deletedState', deletedOpen ? '' : 'DELETED')}>
                {deletedOpen ? '활성 작업 보기' : deletedCount === null ? '삭제된 작업 보기' : `삭제된 작업 ${deletedCount}개`}
            </button>

            {form && <ModalDialog
                titleId="task-form-title"
                closeDisabled={submitting}
                title={dueDateConfirmationOpen ? '프로젝트 마감일을 넘습니다' : form.taskId ? '작업 수정' : '작업 추가'}
                description={dueDateConfirmationOpen && project.dueDate
                    ? `프로젝트 마감일은 ${project.dueDate}, 작업 종료일은 ${form.endDate}입니다.`
                    : '작업 종류와 담당자, 일정과 금액을 입력합니다.'}
                onRequestClose={() => dueDateConfirmationOpen ? setDueDateConfirmationOpen(false) : closeForm()}
            >{dueDateConfirmationOpen ? <div className="project-task-dialog-body">
                <p>일정을 다시 확인해 주세요. 그대로 저장해도 프로젝트 마감일은 변경되지 않습니다.</p>
                <div>
                    <button ref={dueDateBackRef} type="button" disabled={submitting} onClick={() => setDueDateConfirmationOpen(false)}>돌아가기</button>
                    <button type="button" className="primary-button" disabled={submitting} onClick={() => void persistForm()}>그래도 저장</button>
                </div>
            </div> : <form ref={taskFormRef} className="project-task-form" noValidate onSubmit={event => void submitForm(event)}>
                {fieldErrors.form && <div className="project-task-form__wide" data-form-error tabIndex={-1}><FeedbackMessage type="error" message={fieldErrors.form} /></div>}
                <label>
                    작업 종류 (필수)
                    <select required disabled={submitting} aria-invalid={Boolean(fieldErrors.taskTypeId)} aria-describedby={fieldErrors.taskTypeId ? 'task-type-error' : undefined} data-autofocus value={form.taskTypeId} onChange={event => setForm({ ...form, taskTypeId: Number(event.target.value) })}>{taskTypes.filter(type => type.active || type.taskTypeId === form.taskTypeId).map(type => <option key={type.taskTypeId} value={type.taskTypeId}>{type.name}</option>)}</select>
                    {fieldErrors.taskTypeId && <span id="task-type-error" role="alert">{fieldErrors.taskTypeId}</span>}
                </label>
                <label>
                    담당자 (필수)
                    <select required disabled={submitting} aria-invalid={assigneeUnavailable || Boolean(fieldErrors.assigneeProjectMemberId)}
                        aria-describedby={fieldErrors.assigneeProjectMemberId ? 'task-assignee-error' : undefined}
                        value={assigneeUnavailable ? '' : form.assigneeProjectMemberId}
                        onChange={event => {
                            setForm({ ...form, assigneeProjectMemberId: Number(event.target.value) });
                            setFieldErrors(current => ({ ...current, assigneeProjectMemberId: '' }));
                        }}>
                        {assigneeUnavailable && <option value="" disabled>담당자를 다시 선택해 주세요.</option>}
                        {activeMembers.map(member => <option key={member.workspaceMemberId} value={getProjectMemberId(projectId, member.workspaceMemberId)}>{member.name}</option>)}
                    </select>
                    {fieldErrors.assigneeProjectMemberId && <span id="task-assignee-error" role="alert">{fieldErrors.assigneeProjectMemberId}</span>}
                </label>
                <label className="project-task-form__wide">
                    작업 내용 (선택)
                    <input disabled={submitting} aria-invalid={Boolean(fieldErrors.content)} aria-describedby={fieldErrors.content ? 'task-content-error' : undefined} value={form.content ?? ''} maxLength={150} onChange={event => setForm({ ...form, content: event.target.value })} placeholder="작업 범위나 전달사항을 입력하세요" />
                    {fieldErrors.content && <span id="task-content-error" role="alert">{fieldErrors.content}</span>}
                </label>
                <label>
                    시작일 (선택)
                    <input disabled={submitting} aria-invalid={Boolean(fieldErrors.startDate)} aria-describedby={fieldErrors.startDate ? 'task-start-date-error' : undefined} type="date" value={form.startDate ?? ''} onChange={event => { setForm({ ...form, startDate: event.target.value }); setFieldErrors(current => ({ ...current, endDate: '' })); }} />
                    {fieldErrors.startDate && <span id="task-start-date-error" role="alert">{fieldErrors.startDate}</span>}
                </label>
                <label>
                    종료일 (선택)
                    <input disabled={submitting} aria-invalid={Boolean(fieldErrors.endDate)} aria-describedby={fieldErrors.endDate ? 'task-end-date-error' : undefined} type="date" value={form.endDate ?? ''} onChange={event => { setForm({ ...form, endDate: event.target.value }); setFieldErrors(current => ({ ...current, endDate: '' })); }} />
                    {fieldErrors.endDate && <span id="task-end-date-error" role="alert">{fieldErrors.endDate}</span>}
                </label>
                <label className="project-task-form__wide">
                    지급 예정 금액 (필수)
                    <input required disabled={submitting} aria-invalid={Boolean(fieldErrors.workerAmount)} aria-describedby={fieldErrors.workerAmount ? 'task-worker-amount-error' : undefined} inputMode="decimal" value={form.workerAmount} onBlur={normalizeAmount} onChange={event => setForm({ ...form, workerAmount: event.target.value })} />
                    {fieldErrors.workerAmount && <span id="task-worker-amount-error" role="alert">{fieldErrors.workerAmount}</span>}
                </label>
                <div className="project-task-form__actions"><button type="button" disabled={submitting} onClick={closeForm}>취소</button><button type="submit" className="primary-button" disabled={submitting || assigneeUnavailable}>{submitting ? '저장 중…' : '저장'}</button></div>
            </form>}</ModalDialog>}

            {deletionTask && <ModalDialog
                titleId="task-deletion-title"
                title={deletionTask.deletedAt ? '작업 복원' : '작업 삭제'}
                description={`${deletionTask.content || deletionTask.taskTypeName} · ${deletionTask.assigneeName} · ${STATUS_LABELS[deletionTask.status]}`}
                closeDisabled={submitting}
                onRequestClose={() => setDialog(null)}
            >
                <div className="project-task-dialog-body">
                    <p>지급 예정 금액 {deletionTask.workerAmount === undefined ? '확인 권한 없음' : `${formatMoney(deletionTask.workerAmount)}원`} · 일정 {formatSchedule(deletionTask.startDate, deletionTask.endDate)}</p>
                    <p>{deletionTask.deletedAt ? '복원하면 작업 수와 예정 비용, 담당자의 미완료 작업 집계에 다시 포함됩니다.' : '삭제하면 일반 목록과 작업 수, 예정 비용, 일정 및 담당자의 미완료 작업 집계에서 제외됩니다.'}</p>
                    <div>
                        <button type="button" disabled={submitting} onClick={() => setDialog(null)}>취소</button>
                        <button type="button" className="primary-button" disabled={submitting} onClick={() => void confirmDeletion(deletionTask)}>
                            {submitting ? '처리 중…' : deletionTask.deletedAt ? '복원' : '삭제'}
                        </button>
                    </div>
                </div>
            </ModalDialog>}

            {/* 빠르게 닫아도 갱신된 카드의 활성 버튼으로 복귀할 수 있을 때 안내를 엽니다. */}
            {dialog?.kind === 'upload' && !listLoading && <ModalDialog
                titleId="task-upload-complete-title"
                title="모든 작업이 완료되었습니다"
                description="영상 업로드까지 마쳤다면 프로젝트 상태도 함께 정리할 수 있습니다."
                closeDisabled={submitting}
                onRequestClose={() => setDialog(null)}
            >
                <div className="project-task-dialog-body">
                    <p>프로젝트를 업로드 완료 상태로 전환하시겠습니까?</p>
                    <div>
                        <button type="button" disabled={submitting} onClick={() => setDialog(null)}>나중에</button>
                        <button type="button" className="primary-button" disabled={submitting} onClick={() => void completeProjectUpload()}>업로드 완료로 전환</button>
                    </div>
                </div>
            </ModalDialog>}

            {rejectionTask && <ModalDialog titleId="task-rejection-title" closeDisabled={submitting} title="작업 반려" description="담당자가 수정 방향을 이해할 수 있도록 반려 사유를 입력해 주세요." onRequestClose={resetTaskDialog}><div className="project-task-dialog-body"><label>반려 사유 (필수)<textarea required data-autofocus maxLength={500} value={rejectionReason} aria-invalid={Boolean(rejectionReasonError)} aria-describedby={rejectionReasonError ? 'task-rejection-reason-error' : undefined} onChange={event => { setRejectionReason(event.target.value); if (rejectionReasonError) setRejectionReasonError(''); }} />{rejectionReasonError && <span id="task-rejection-reason-error" className="project-task-dialog-body__error">{rejectionReasonError}</span>}</label><div><button type="button" disabled={submitting} onClick={resetTaskDialog}>취소</button><button type="button" className="primary-button" disabled={submitting} onClick={submitRejection}>반려</button></div></div></ModalDialog>}

            {historyDialog && <ModalDialog
                titleId="task-history-title"
                title="작업 이력"
                description={`${historyDialog.task.taskTypeName}의 변경 기록입니다.`}
                onRequestClose={() => setDialog(null)}
            >
                <div className="project-task-history">
                    {!historyResult ? <p role="status">작업 이력을 불러오는 중입니다.</p>
                        : !historyResult.success ? <FeedbackMessage
                            type="error"
                            message={historyResult.message}
                            onRetry={isRetryableReadError(historyResult.errorCode) ? () => void openHistory(historyDialog.task) : undefined}
                        />
                        : historyResult.data.length === 0 ? <p>표시할 작업 이력이 없습니다.</p>
                        : historyResult.data.map(history => <article key={history.historyId}>
                            <header><strong>{HISTORY_LABELS[history.eventType]}</strong><time>{new Date(history.processedAt).toLocaleString('ko-KR')}</time></header>
                            <p className="project-task-history__actor">{history.processedByName} 님이 처리했습니다.</p>
                            {history.toStatus && <TaskStatusHistoryFlow fromStatus={history.fromStatus} toStatus={history.toStatus} />}
                            {history.rejectionReason && <p className="project-task-history__reason"><strong>반려 사유</strong>{history.rejectionReason}</p>}
                            {history.changedFields.map(field => <p className="project-task-history__field" key={field.field}><strong>{field.label}</strong><span>{field.previousValue ?? '없음'}</span><span aria-hidden="true">→</span><span>{field.nextValue ?? '없음'}</span></p>)}
                        </article>)}
                </div>
            </ModalDialog>}
            </ProjectDetailHeader>
        </section>
    );
}

export default ProjectTasksPage;
