import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { useParams } from 'react-router';

import { isRetryableReadError, toApiFailureResponse } from '../api/errors';
import type { ApiFailureResponse } from '../api/types';
import { resolveProjectAccess } from '../api/projects/projectAccess';
import { readProject, subscribeProjectChanges } from '../api/projects/projectStore';
import {
    addProjectMembers,
    getProjectMemberCandidates,
    getProjectMemberHistories,
    getProjectMembers,
    removeProjectMember,
    transferProjectOwnership,
    updateProjectMemberPermission,
    type ProjectMemberRequestContext
} from '../api/projects/projectMembers';
import FeedbackMessage, { type FeedbackMessageType } from '../components/common/FeedbackMessage';
import ModalDialog from '../components/common/ModalDialog';
import ProjectDetailHeader from '../components/projects/ProjectDetailHeader';
import { useAuth } from '../contexts/AuthContext';
import { useWorkspace } from '../hooks/useWorkspace';
import { useWorkspaceAdminLoss } from '../hooks/useWorkspaceAdminLoss';
import { PROFESSIONAL_ROLE_LABELS } from '../professionalRoles';
import type {
    ProjectMemberCandidate,
    ProjectMemberHistoryItem,
    ProjectMemberItem,
    ProjectMemberListData,
    ProjectMemberPermission
} from '../types/project';
import './ProjectGroupPage.css';
import './ProjectsPage.css';
import './ProjectMembersPage.css';

type Feedback = { type: FeedbackMessageType; message: string };
type ConfirmAction = { kind: 'DOWNGRADE' | 'REMOVE'; member: ProjectMemberItem };
type TransferState = { member: ProjectMemberItem; step: 1 | 2; email: string };

/** 사용자 세션과 현재 제작팀 권한을 Project Member API 문맥으로 변환합니다. */
function createRequestContext(userId: number, userName: string, workspaceRole: ProjectMemberRequestContext['workspaceRole']): ProjectMemberRequestContext {
    return { userId, userName, workspaceRole };
}

/** ISO 시각을 참여자 카드와 이력에서 읽기 쉬운 한국어 날짜로 표시합니다. */
function formatDate(value: string | null): string {
    return value ? new Date(value).toLocaleString('ko-KR') : '—';
}

/** 프로젝트 참여자 추가·권한·참여 종료·소유권 이력을 전용 화면에서 관리합니다. */
function ProjectMembersPage() {
    const { projectId: rawProjectId } = useParams();
    const projectId = Number(rawProjectId);
    const { user } = useAuth();
    const { currentWorkspace } = useWorkspace();
    const [data, setData] = useState<ProjectMemberListData | null>(null);
    const [loading, setLoading] = useState(true);
    const [readError, setReadError] = useState<ApiFailureResponse | null>(null);
    const [submitting, setSubmitting] = useState(false);
    const [feedback, setFeedback] = useState<Feedback | null>(null);
    const [addOpen, setAddOpen] = useState(false);
    const [candidates, setCandidates] = useState<ProjectMemberCandidate[]>([]);
    const [selectedIds, setSelectedIds] = useState<number[]>([]);
    const [permission, setPermission] = useState<ProjectMemberPermission>('EDIT');
    const [confirmAction, setConfirmAction] = useState<ConfirmAction | null>(null);
    const [transfer, setTransfer] = useState<TransferState | null>(null);
    const transferContinueRef = useRef<HTMLButtonElement>(null);
    const transferEmailRef = useRef<HTMLInputElement>(null);
    const [historyMember, setHistoryMember] = useState<ProjectMemberItem | null>(null);
    const [histories, setHistories] = useState<ProjectMemberHistoryItem[]>([]);
    const [inactiveOpen, setInactiveOpen] = useState(false);
    const latestMemberRequestIdRef = useRef(0);
    const latestCandidateRequestIdRef = useRef(0);
    const latestHistoryRequestIdRef = useRef(0);
    const activeViewContextRef = useRef(0);

    const context = useMemo(() => user && currentWorkspace
        ? createRequestContext(user.userId, user.name, currentWorkspace.myRole)
        : null, [currentWorkspace, user]);
    const viewContextKey = `${currentWorkspace?.workspaceId ?? 'none'}:${Number.isInteger(projectId) ? projectId : 'invalid'}`;

    // Paint 전에 현재 조회 문맥을 갱신해 이전 제작팀·Project 응답이 새 화면을 덮어쓰지 못하게 합니다.
    useLayoutEffect(() => {
        activeViewContextRef.current += 1;
    }, [viewContextKey]);

    /** 최신 참여자 상태를 다시 조회해 화면과 Mock API의 경쟁 조건 판정을 일치시킵니다. */
    const refresh = useCallback(async (showLoading = true) => {
        if (!currentWorkspace || !context || !Number.isInteger(projectId)) return false;
        const requestId = ++latestMemberRequestIdRef.current;
        const requestContextKey = activeViewContextRef.current;
        if (showLoading) setLoading(true);
        const response = await getProjectMembers(currentWorkspace.workspaceId, projectId, context).catch(toApiFailureResponse);
        if (requestId !== latestMemberRequestIdRef.current || activeViewContextRef.current !== requestContextKey) return false;
        setData(response.success ? response.data : null);
        setReadError(response.success ? null : response);
        setLoading(false);
        return response.success;
    }, [currentWorkspace, context, projectId]);

    useEffect(() => {
        void refresh();
    }, [refresh]);

    const resetView = useCallback(() => {
        latestCandidateRequestIdRef.current += 1;
        latestHistoryRequestIdRef.current += 1;
        setData(null);
        setReadError(null);
        setLoading(true);
        setSubmitting(false);
        setFeedback(null);
        setAddOpen(false);
        setCandidates([]);
        setSelectedIds([]);
        setConfirmAction(null);
        setTransfer(null);
        setHistoryMember(null);
        setHistories([]);
        setInactiveOpen(false);
    }, []);

    useEffect(resetView, [resetView, viewContextKey]);
    useWorkspaceAdminLoss(() => {
        // 소유권 이전과 강등이 연이어 오면 직전 목록이 아직 이전 소유자를 가리킬 수 있습니다.
        const project = currentWorkspace && readProject(currentWorkspace.workspaceId, projectId);
        if (!project || !user || !resolveProjectAccess(project, user.userId)?.canManageProject) {
            activeViewContextRef.current += 1;
            resetView();
        }
    });

    /** 현재 문맥의 참여 후보를 다시 읽고 필요하면 여전히 유효한 선택만 보존합니다. */
    const loadCandidates = useCallback(async (candidateId?: number, preserveSelection = false) => {
        if (!currentWorkspace || !context) return false;
        const requestId = ++latestCandidateRequestIdRef.current;
        const requestContextKey = activeViewContextRef.current;
        const response = await getProjectMemberCandidates(currentWorkspace.workspaceId, projectId, context);
        if (requestId !== latestCandidateRequestIdRef.current || activeViewContextRef.current !== requestContextKey) return false;
        if (!response.success) {
            setFeedback({ type: 'error', message: response.message });
            return false;
        }

        setCandidates(response.data);
        const validIds = new Set(response.data.map(item => item.workspaceMemberId));
        setSelectedIds(current => preserveSelection
            ? current.filter(id => validIds.has(id))
            : candidateId && validIds.has(candidateId) ? [candidateId] : []);
        return true;
    }, [context, currentWorkspace, projectId]);

    // 권한을 잃거나 보관되면 대기 중인 관리 응답까지 폐기합니다. 관리가 가능하면 유효한 추가 입력을 보존합니다.
    useLayoutEffect(() => subscribeProjectChanges((before, after, source) => {
        if (!before || before.workspaceId !== currentWorkspace?.workspaceId || before.projectId !== projectId) return;
        const ownerChanged = before.ownerWorkspaceMemberId !== after?.ownerWorkspaceMemberId;
        const archiveChanged = before.archivedAt !== after?.archivedAt;
        if (!ownerChanged && !archiveChanged && after) {
            if (source !== 'remote') return;
            // 상태만 변경됐을 때는 열려 있는 참여자 확인창과 이력에 영향을 주지 않습니다.
            const membersChanged = before.members.length !== after.members.length || before.members.some((member, index) => {
                const next = after.members[index];
                return member.workspaceMemberId !== next.workspaceMemberId || member.active !== next.active
                    || member.permission !== next.permission;
            });
            if (!membersChanged) {
                if (before.status !== after.status) void refresh(false);
                return;
            }
        }
        if (!after || !user || !resolveProjectAccess(after, user.userId)?.canManageProject || archiveChanged) {
            if (source === 'remote') activeViewContextRef.current += 1;
            resetView();
            void refresh();
            return;
        }
        if (source === 'remote') {
            if (addOpen) void loadCandidates(undefined, true);
            // 이전 대상이나 확인 당시 권한이 달라졌다면 새 참여자 목록에서 다시 선택해야 합니다.
            const unchanged = (member: ProjectMemberItem) => after.members.some(item =>
                item.workspaceMemberId === member.workspaceMemberId && item.active && !item.isOwner
                && item.permission === member.permission);
            setConfirmAction(current => current && unchanged(current.member) ? current : null);
            setTransfer(current => current && !ownerChanged && unchanged(current.member) ? current : null);
            latestHistoryRequestIdRef.current += 1;
            setHistoryMember(null);
            setHistories([]);
        }
        void refresh(false);
    }), [addOpen, currentWorkspace?.workspaceId, loadCandidates, projectId, user, refresh, resetView]);

    /** 참여 후보를 최신 상태로 불러오고 선택값을 초기화한 뒤 추가 모달을 엽니다. */
    async function openAdd(candidateId?: number) {
        setFeedback(null);
        if (!await loadCandidates(candidateId)) return;
        setPermission('EDIT');
        setAddOpen(true);
    }

    /** 동시성 충돌 시 현재 문맥의 목록과 선택 후보를 복구하고 기존 오류 안내를 유지합니다. */
    async function recoverStateConflict(message: string, refreshCandidateList = false) {
        const recoveryContextKey = activeViewContextRef.current;
        await refresh(false);
        if (activeViewContextRef.current !== recoveryContextKey) return;
        if (refreshCandidateList) await loadCandidates(undefined, true);
        if (activeViewContextRef.current !== recoveryContextKey) return;
        setConfirmAction(null);
        setTransfer(null);
        setFeedback({ type: 'error', message });
    }

    /** 선택한 후보를 한 권한으로 일괄 추가하며 실패 시 어떤 멤버도 변경하지 않습니다. */
    async function submitAdd() {
        if (!currentWorkspace || !context || selectedIds.length === 0) return;
        const requestContextKey = activeViewContextRef.current;
        setSubmitting(true);
        const response = await addProjectMembers(currentWorkspace.workspaceId, projectId, { workspaceMemberIds: selectedIds, permissionLevel: permission }, context);
        if (activeViewContextRef.current !== requestContextKey) return;
        setSubmitting(false);
        if (!response.success) {
            if (response.errorCode === 'PROJECT_MEMBER_STATE_CHANGED') {
                await recoverStateConflict(response.message, true);
                return;
            }
            setFeedback({ type: 'error', message: response.message });
            return;
        }

        setData(response.data);
        setAddOpen(false);
        const restored = response.data.restoredIncompleteTaskCount;
        setFeedback({ type: 'success', message: restored > 0 ? `${response.message} 미완료 작업 ${restored}건의 담당 자격이 다시 활성화되었습니다.` : response.message ?? '참여자를 추가했습니다.' });
    }

    /** 즉시 허용되는 승격 또는 확인이 끝난 강등을 최신 상태 검증과 함께 반영합니다. */
    async function changePermission(member: ProjectMemberItem, next: ProjectMemberPermission) {
        if (!currentWorkspace || !context) return;
        const requestContextKey = activeViewContextRef.current;
        setSubmitting(true);
        const response = await updateProjectMemberPermission(currentWorkspace.workspaceId, projectId, member.projectMemberId, next, context);
        if (activeViewContextRef.current !== requestContextKey) return;
        setSubmitting(false);
        if (!response.success) {
            if (response.errorCode === 'PROJECT_MEMBER_STATE_CHANGED') {
                await recoverStateConflict(response.message);
                return;
            }
            setFeedback({ type: 'error', message: response.message });
            return;
        }
        setData(response.data);
        setConfirmAction(null);
        setFeedback({ type: 'success', message: response.message ?? '참여 권한을 변경했습니다.' });
    }

    /** 참여 종료 전 영향 확인 모달을 거친 대상을 비활성 상태로 전환합니다. */
    async function remove(member: ProjectMemberItem) {
        if (!currentWorkspace || !context) return;
        const requestContextKey = activeViewContextRef.current;
        setSubmitting(true);
        const response = await removeProjectMember(currentWorkspace.workspaceId, projectId, member.projectMemberId, context);
        if (activeViewContextRef.current !== requestContextKey) return;
        setSubmitting(false);
        if (!response.success) {
            if (response.errorCode === 'PROJECT_MEMBER_STATE_CHANGED') {
                await recoverStateConflict(response.message);
                return;
            }
            setFeedback({ type: 'error', message: response.message });
            return;
        }
        setData(response.data);
        setConfirmAction(null);
        setFeedback({ type: 'success', message: response.message ?? '프로젝트 참여를 종료했습니다.' });
    }

    /** 이전 대상을 유지한 채 확인 단계를 이동하고 바뀐 단계의 조작으로 포커스를 옮깁니다. */
    function showTransferStep(step: TransferState['step']) {
        setFeedback(null);
        setTransfer(current => current ? { ...current, step, email: '' } : null);
        const target = step === 1 ? transferContinueRef : transferEmailRef;
        window.requestAnimationFrame(() => target.current?.focus());
    }

    /** 닫기·Escape도 이메일 단계에서는 이전 영향 확인으로 돌아갑니다. */
    function closeTransfer() {
        if (submitting) return;
        if (transfer?.step === 2) showTransferStep(1);
        else setTransfer(null);
    }

    /** 대상 이메일을 다시 입력한 2단계 확인 후에만 Project 소유권을 이전합니다. */
    async function transferOwnership() {
        if (!currentWorkspace || !context || !transfer || transfer.email !== transfer.member.email) return;
        const requestContextKey = activeViewContextRef.current;
        setSubmitting(true);
        const response = await transferProjectOwnership(currentWorkspace.workspaceId, projectId, transfer.member.projectMemberId, context);
        if (activeViewContextRef.current !== requestContextKey) return;
        setSubmitting(false);
        if (!response.success) {
            if (response.errorCode === 'PROJECT_MEMBER_STATE_CHANGED') {
                await recoverStateConflict(response.message);
                return;
            }
            setFeedback({ type: 'error', message: response.message });
            return;
        }
        setData(response.data);
        setTransfer(null);
        setFeedback({ type: 'success', message: response.message ?? '프로젝트 소유권을 이전했습니다.' });
    }

    /** 관리 권한 사용자에게 선택한 참여자의 기준선 이후 변경 이력을 표시합니다. */
    async function openHistory(member: ProjectMemberItem) {
        if (!currentWorkspace || !context) return;
        const requestId = ++latestHistoryRequestIdRef.current;
        const requestContextKey = activeViewContextRef.current;
        setFeedback(null);
        setHistoryMember(member);
        setHistories([]);
        const response = await getProjectMemberHistories(currentWorkspace.workspaceId, projectId, member.projectMemberId, context);
        if (requestId !== latestHistoryRequestIdRef.current || activeViewContextRef.current !== requestContextKey) return;
        if (response.success) setHistories(response.data);
        else setFeedback({ type: 'error', message: response.message });
    }

    if (!Number.isInteger(projectId)) return <section className="project-area-page"><FeedbackMessage type="error" message="올바르지 않은 프로젝트 주소입니다." /></section>;
    if (loading) return <section className="project-area-page"><p className="project-state">참여자 정보를 불러오는 중...</p></section>;
    if (!data) return <section className="project-area-page">
        <FeedbackMessage type="error" message={readError?.message ?? '참여자 정보를 확인할 수 없습니다.'}
            onRetry={readError && isRetryableReadError(readError.errorCode) ? () => void refresh() : undefined} />
    </section>;

    const eligibleOwnerCount = data.activeMembers.filter(member => !member.isOwner && member.permission === 'EDIT').length;
    const modalError = feedback?.type === 'error' && (addOpen || confirmAction || transfer || historyMember)
        ? <FeedbackMessage type="error" message={feedback.message} />
        : null;
    return (
        <section className="project-area-page project-members-page">
            <ProjectDetailHeader projectId={projectId} title={data.projectTitle} channelName={data.channelName} ownerName={data.ownerName} status={data.status}>
            {feedback && !modalError && <FeedbackMessage type={feedback.type} message={feedback.message} />}
            {data.archived && <FeedbackMessage type="info" message="보관된 프로젝트입니다. 소유권 이전을 제외한 참여자 변경은 보관 해제 후 가능합니다." />}
            <div className="project-members-toolbar"><div><h2>프로젝트 참여자</h2><p>참여 권한과 소유권, 참여 이력을 관리합니다.</p></div>{data.canManage && <button className="project-button project-button--primary" disabled={data.archived} title={data.archived ? '보관을 해제한 뒤 참여자를 추가할 수 있습니다.' : undefined} onClick={() => void openAdd()}>참여자 추가</button>}</div>
            {data.canManage && eligibleOwnerCount === 0 && <p className="project-members-guide">소유권을 이전하려면 먼저 편집 권한 참여자를 추가하거나 기존 참여자를 편집 권한으로 변경해 주세요.</p>}

            <div className="project-member-list">
                {data.activeMembers.map(member => (
                    <MemberCard
                        key={member.projectMemberId}
                        member={member}
                        canManage={data.canManage}
                        archived={data.archived}
                        submitting={submitting}
                        onPromote={() => void changePermission(member, 'EDIT')}
                        onDowngrade={() => { setFeedback(null); setConfirmAction({ kind: 'DOWNGRADE', member }); }}
                        onRemove={() => { setFeedback(null); setConfirmAction({ kind: 'REMOVE', member }); }}
                        onTransfer={() => { setFeedback(null); setTransfer({ member, step: 1, email: '' }); }}
                        onHistory={() => void openHistory(member)}
                    />
                ))}
            </div>

            {data.inactiveMembers.length > 0 && (
                <section className="project-inactive-members">
                    <button type="button" className="project-inactive-members__toggle" aria-expanded={inactiveOpen} onClick={() => setInactiveOpen(current => !current)}>
                        참여 종료 {data.inactiveMembers.length}명 <span>{inactiveOpen ? '▲' : '▼'}</span>
                    </button>
                    {inactiveOpen && <div className="project-member-list project-member-list--inactive">{data.inactiveMembers.map(member => (
                        <MemberCard key={member.projectMemberId} member={member} canManage={data.canManage} archived={data.archived} submitting={submitting} inactive onRejoin={() => void openAdd(member.workspaceMemberId)} onHistory={() => void openHistory(member)} />
                    ))}</div>}
                </section>
            )}

            {data.canManage && addOpen && <ModalDialog closeDisabled={submitting} titleId="project-member-add-title" title="프로젝트 참여자 추가" description="제작팀 멤버를 선택하고 모두에게 적용할 프로젝트 권한을 정합니다." onRequestClose={() => !submitting && setAddOpen(false)}>
                {modalError}
                <div className="project-member-modal">
                    <fieldset className="project-member-permission"><legend>공통 권한 (필수)</legend><label><input required type="radio" name="new-member-permission" checked={permission === 'EDIT'} onChange={() => setPermission('EDIT')} /> 편집</label><label><input required type="radio" name="new-member-permission" checked={permission === 'VIEW'} onChange={() => setPermission('VIEW')} /> 보기</label></fieldset>
                    <strong id="project-member-candidate-title">추가할 멤버 (1명 이상 필수)</strong>
                    <div className="project-member-candidates" role="group" aria-labelledby="project-member-candidate-title">{candidates.length === 0 ? <p>추가할 수 있는 제작팀 멤버가 없습니다.</p> : candidates.map(candidate => <label key={candidate.workspaceMemberId}><input type="checkbox" checked={selectedIds.includes(candidate.workspaceMemberId)} onChange={() => setSelectedIds(current => current.includes(candidate.workspaceMemberId) ? current.filter(id => id !== candidate.workspaceMemberId) : [...current, candidate.workspaceMemberId])} /><span><strong>{candidate.name}</strong><small>{candidate.email} · {candidate.professionalRoles.map(role => PROFESSIONAL_ROLE_LABELS[role]).join(', ')}</small>{candidate.rejoining && <em>기존 참여 기록 재사용{permission === 'EDIT' && candidate.incompleteTaskCount > 0 ? ` · 미완료 작업 ${candidate.incompleteTaskCount}건 자격 회복` : ''}</em>}</span></label>)}</div>
                    <div className="project-member-modal__actions"><button className="project-button" disabled={submitting} onClick={() => setAddOpen(false)}>취소</button><button className="project-button project-button--primary" disabled={submitting || selectedIds.length === 0} onClick={() => void submitAdd()}>{submitting ? '추가 중...' : `${selectedIds.length}명 추가`}</button></div>
                </div>
            </ModalDialog>}

            {data.canManage && confirmAction && <ModalDialog closeDisabled={submitting} titleId="project-member-confirm-title" title={confirmAction.kind === 'DOWNGRADE' ? '보기 권한으로 변경' : '프로젝트 참여 종료'} description="담당 작업과 프로젝트 접근에 미치는 영향을 확인해 주세요." onRequestClose={() => !submitting && setConfirmAction(null)}>
                {modalError}
                <div className="project-member-modal"><div className="project-member-impact"><strong>{confirmAction.member.name}</strong><p>{confirmAction.kind === 'DOWNGRADE' ? '프로젝트 내용을 더 이상 수정할 수 없습니다.' : '프로젝트 접근이 종료되지만 과거 작업과 참여 이력은 보존됩니다.'}</p>{confirmAction.kind === 'REMOVE' && confirmAction.member.userId === user?.userId && <div className="project-member-impact__warning"><p>해당 프로젝트의 채팅 참여가 종료됩니다.</p><p>제작팀 소유자·관리자 권한은 유지됩니다.</p></div>}{confirmAction.member.incompleteTaskCount > 0 && <p className="project-member-impact__warning">미완료 작업 {confirmAction.member.incompleteTaskCount}건에 담당자 재지정 필요 표시가 생깁니다.</p>}</div><div className="project-member-modal__actions"><button className="project-button" disabled={submitting} onClick={() => setConfirmAction(null)}>취소</button><button className="project-button project-button--danger" disabled={submitting} onClick={() => void (confirmAction.kind === 'DOWNGRADE' ? changePermission(confirmAction.member, 'VIEW') : remove(confirmAction.member))}>확인하고 변경</button></div></div>
            </ModalDialog>}

            {data.canManage && transfer && <ModalDialog closeDisabled={submitting} titleId="project-owner-transfer-title" title="프로젝트 소유권 이전" description={currentWorkspace?.myRole === 'MEMBER' ? '이전 후 다시 변경하려면 새 소유자 또는 제작팀 관리자의 협조가 필요합니다.' : '이전 후에도 제작팀 관리 권한으로 소유권을 다시 변경할 수 있습니다.'} onRequestClose={closeTransfer}>
                {modalError}
                <div className="project-member-modal project-owner-transfer">
                    <strong>{transfer.member.name} 님에게 소유권을 이전합니다.</strong>
                    {transfer.step === 1 ? <>
                        <ul>
                            <li>새 소유자는 참여자와 프로젝트 설정을 관리할 수 있습니다.</li>
                            <li>현재 소유자는 편집 참여자로 남습니다.</li>
                            <li>보관된 프로젝트라면 보관 상태가 그대로 유지됩니다.</li>
                        </ul>
                        <div className="project-member-modal__actions">
                            <button className="project-button" onClick={closeTransfer}>취소</button>
                            <button ref={transferContinueRef} className="project-button project-button--danger" onClick={() => showTransferStep(2)}>계속</button>
                        </div>
                    </> : <>
                        <label>
                            <span>대상 이메일 확인 (필수)</span>
                            <strong className="project-owner-transfer__email">{transfer.member.email}</strong>
                            <input ref={transferEmailRef} required aria-label="대상 이메일 확인" value={transfer.email}
                                onChange={event => setTransfer(current => current ? { ...current, email: event.target.value } : null)} />
                        </label>
                        <div className="project-member-modal__actions">
                            <button className="project-button" disabled={submitting} onClick={closeTransfer}>돌아가기</button>
                            <button className="project-button project-button--danger" disabled={submitting || transfer.email !== transfer.member.email} onClick={() => void transferOwnership()}>{submitting ? '이전 중...' : '소유권 이전'}</button>
                        </div>
                    </>}
                </div>
            </ModalDialog>}

            {data.canManage && historyMember && <ModalDialog titleId="project-member-history-title" title={`${historyMember.name} 님의 참여 이력`} description="최초 기준선 이후의 권한, 참여 상태와 소유권 변경 기록입니다." onRequestClose={() => setHistoryMember(null)}>
                {modalError ?? <ol className="project-member-history">{histories.length === 0 ? <li>표시할 변경 이력이 없습니다.</li> : histories.map(history => <li key={history.historyId}><strong>{history.label}</strong><span>{history.fromPermission && history.toPermission && history.fromPermission !== history.toPermission ? `${history.fromPermission} → ${history.toPermission} · ` : ''}{history.changeSource === 'WORKSPACE_MEMBERSHIP' ? '제작팀 멤버십 · ' : ''}{formatDate(history.changedAt)} · {history.changedByName}</span></li>)}</ol>}
            </ModalDialog>}
            </ProjectDetailHeader>
        </section>
    );
}

type MemberCardProps = {
    member: ProjectMemberItem;
    canManage: boolean;
    archived: boolean;
    submitting: boolean;
    inactive?: boolean;
    onPromote?: () => void;
    onDowngrade?: () => void;
    onRemove?: () => void;
    onTransfer?: () => void;
    onRejoin?: () => void;
    onHistory: () => void;
};

/** 참여자 필드를 고정 Grid 열에 배치해 버튼 수와 무관하게 카드 간 정렬을 유지합니다. */
function MemberCard({ member, canManage, archived, submitting, inactive = false, onPromote, onDowngrade, onRemove, onTransfer, onRejoin, onHistory }: MemberCardProps) {
    const canRejoin = inactive && member.workspaceMemberStatus === 'ACTIVE';
    const workspaceInactiveMessage = member.workspaceMemberStatus === 'REMOVED'
        ? '제작팀에서 제외됨 · 다시 초대한 후 참여시킬 수 있습니다.'
        : member.workspaceMemberStatus === 'LEFT'
            ? '제작팀에서 탈퇴함 · 다시 초대한 후 참여시킬 수 있습니다.'
            : null;

    return (
        <article className={`project-member-card${inactive ? ' project-member-card--inactive' : ''}`}>
            <div className="project-member-card__identity"><strong>{member.name}</strong><span>{member.email}</span></div>
            <div className="project-member-card__roles">{member.professionalRoles.map(role => <span key={role}>{PROFESSIONAL_ROLE_LABELS[role]}</span>)}</div>
            <div className="project-member-card__access"><span className={member.isOwner ? 'project-member-badge project-member-badge--owner' : member.permission === 'EDIT' ? 'project-member-badge project-member-badge--edit' : 'project-member-badge project-member-badge--view'}>{member.isOwner ? '프로젝트 소유자' : member.permission === 'EDIT' ? '편집' : '보기'}</span>{workspaceInactiveMessage && <small className="project-member-card__workspace-state">{workspaceInactiveMessage}</small>}{member.incompleteTaskCount > 0 && <small>{inactive || member.permission === 'VIEW' ? `담당자 재지정 필요 · ${member.incompleteTaskCount}건` : `미완료 작업 ${member.incompleteTaskCount}건`}</small>}</div>
            <div className="project-member-card__date"><small>{inactive ? '참여 종료' : '최근 참여'}</small><span>{formatDate(inactive ? member.leftAt : member.joinedAt)}</span></div>
            <div className="project-member-card__actions">
                {canManage && !inactive && !member.isOwner && member.permission === 'VIEW' && <button className="project-button" disabled={archived || submitting} onClick={onPromote}>편집으로 변경</button>}
                {canManage && !inactive && !member.isOwner && member.permission === 'EDIT' && <button className="project-button" disabled={archived || submitting} onClick={onDowngrade}>보기로 변경</button>}
                {canManage && !inactive && !member.isOwner && member.permission === 'EDIT' && <button className="project-button" disabled={submitting} onClick={onTransfer}>소유권 이전</button>}
                {canManage && !inactive && <button className="project-button project-button--danger" disabled={archived || submitting || member.isOwner} title={member.isOwner ? '소유권을 먼저 이전해 주세요.' : undefined} onClick={onRemove}>{member.isOwner ? '소유자는 제외 불가' : '참여 종료'}</button>}
                {canManage && canRejoin && <button className="project-button" disabled={archived || submitting} onClick={onRejoin}>다시 참여</button>}
                {canManage && <button className="project-button" onClick={onHistory}>이력</button>}
            </div>
        </article>
    );
}

export default ProjectMembersPage;
