import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { useLocation, useSearchParams } from 'react-router';
import {
    confirmWorkspaceSettlement, createWorkspaceSettlement, deleteWorkspaceSettlementDraft, getWorkspaceSettlement,
    listWorkspaceSettlements, markWorkspaceSettlementPaid, recalculateWorkspaceSettlement
} from '../api/settlements/settlements';
import FeedbackMessage from '../components/common/FeedbackMessage';
import ModalDialog from '../components/common/ModalDialog';
import SettlementCreateForm from '../components/settlements/SettlementCreateForm';
import SettlementFilters from '../components/settlements/SettlementFilters';
import { SettlementChanges, SettlementHistory, SettlementItems, SettlementStatusBadge, SettlementWorker } from '../components/settlements/SettlementDetails';
import { useAuth } from '../contexts/AuthContext';
import { useWorkspace } from '../hooks/useWorkspace';
import { shouldFocusNotificationTarget } from '../navigation/notificationNavigationHistory';
import { readSettlementId, readSettlementQuery } from '../routes/settlementQuery';
import type { SettlementDetail, SettlementDraftRequest, SettlementRecalculation, SettlementSummary } from '../types/settlement';
import { formatMoney } from '../utils/decimal';

import './ProjectGroupPage.css';
import './WorkspaceSettlementPage.css';

type List = { items: SettlementSummary[]; totalCount: number; page: number; size: number };
type Action = 'confirm' | 'pay' | 'delete';
type Notice = { listKey: string; settlementId: number | undefined; type: 'error' | 'success'; message: string };
const ACTIONS = {
    confirm: { title: '정산 확정', help: '작업과 지급액을 확정합니다. 확정을 되돌릴 수 없습니다.', complete: '정산을 확정했습니다.' },
    pay: { title: '지급 완료', help: '실제 지급을 마친 뒤 기록해 주세요. 지급 완료를 되돌릴 수 없습니다.', complete: '지급 완료를 기록했습니다.' },
    delete: { title: '초안 삭제', help: '초안을 삭제하면 포함된 작업을 다시 정산할 수 있습니다.', complete: '초안을 삭제했습니다.' }
};

/** 처리 결과는 해당 목록 조건과 정산 ID가 일치하는 화면에서만 표시합니다. */
function matchingNotice(notice: Notice | undefined, listKey: string, settlementId?: number) {
    return notice?.listKey === listKey && notice.settlementId === settlementId ? notice : undefined;
}

/** 제작팀과 로그인 사용자 단위로 조회와 변경 상태를 초기화합니다. */
export default function WorkspaceSettlementPage() {
    const { currentWorkspace } = useWorkspace();
    const { user } = useAuth();
    if (!currentWorkspace || !user) return null;
    return <WorkspaceSettlements key={`${currentWorkspace.workspaceId}:${user.userId}`}
        workspaceId={currentWorkspace.workspaceId} workspaceName={currentWorkspace.name} userId={user.userId} />;
}

/** URL 기반 정산 목록과 상세의 관리자 흐름을 제공합니다. */
function WorkspaceSettlements({ workspaceId, userId, workspaceName }: { workspaceId: number; userId: number; workspaceName: string }) {
    const location = useLocation();
    const [params, setParams] = useSearchParams();
    const selectedId = readSettlementId(params, 'settlementId');
    const notificationFocusKey = shouldFocusNotificationTarget(location.state)
        ? location.key
        : undefined;
    const listKey = useMemo(() => {
        const copy = new URLSearchParams(params);
        copy.delete('settlementId');
        return copy.toString();
    }, [params]);
    const query = useMemo(() => readSettlementQuery(new URLSearchParams(listKey)), [listKey]);
    const [listState, setListState] = useState<{ key: string; data?: List; error?: string }>();
    const [detailState, setDetailState] = useState<{ id: number; data?: SettlementDetail; error?: string }>();
    const [reloadList, setReloadList] = useState(0);
    const [reloadDetail, setReloadDetail] = useState(0);
    const [createOpen, setCreateOpen] = useState(false);
    const [candidateRevision, setCandidateRevision] = useState(0);
    const [confirmation, setConfirmation] = useState<{ action: Action; settlement: SettlementDetail }>();
    const [staleDraft, setStaleDraft] = useState<{ settlementId: number; version: number; message: string }>();
    const [changes, setChanges] = useState<SettlementRecalculation>();
    const [noticeState, setNotice] = useState<Notice>();
    const notice = matchingNotice(noticeState, listKey, selectedId);
    const [modalError, setModalError] = useState('');
    const [saving, setSaving] = useState(false);
    const lock = useRef(false);
    const mounted = useRef(false);
    const activeLocation = useRef(location);
    const detailHeading = useRef<HTMLHeadingElement>(null);
    const actionError = useRef<HTMLDivElement>(null);
    const changeSummary = useRef<HTMLDivElement>(null);
    const listHeading = useRef<HTMLHeadingElement>(null);
    const listRows = useRef<HTMLUListElement>(null);
    const deletedRow = useRef<{ key: string; page: number; index: number } | null>(null);
    useLayoutEffect(() => {
        activeLocation.current = location;
    }, [location]);
    useEffect(() => {
        setCreateOpen(false);
        setConfirmation(undefined);
        setChanges(undefined);
        setModalError('');
        // 뒤로 갔다가 다시 돌아와도 이전 지급 결과가 되살아나지 않도록 합니다.
        setNotice(current => matchingNotice(current, listKey, selectedId));
    }, [location, listKey, selectedId]);
    useEffect(() => {
        if (selectedId) {
            detailHeading.current?.focus({ preventScroll: true });
            detailHeading.current?.scrollIntoView({ block: 'start' });
        }
    }, [selectedId]);
    // 같은 정산을 가리키는 새 알림 이력은 상세 상태를 유지한 채 제목 포커스만 복원합니다.
    useEffect(() => {
        if (!selectedId || !notificationFocusKey) return;
        detailHeading.current?.focus({ preventScroll: true });
        detailHeading.current?.scrollIntoView({ block: 'start' });
    }, [notificationFocusKey, selectedId]);
    useEffect(() => {
        mounted.current = true;
        return () => { mounted.current = false; };
    }, []);

    useEffect(() => {
        let active = true;
        listWorkspaceSettlements(workspaceId, userId, query).then(response => {
            if (!active) return;
            setListState(response.success ? { key: listKey, data: response.data } : { key: listKey, error: response.message });
        }).catch(() => {
            if (active) setListState({ key: listKey, error: '정산 목록을 불러오지 못했습니다.' });
        });
        return () => { active = false; };
    }, [workspaceId, userId, query, listKey, reloadList]);

    useEffect(() => {
        if (!selectedId) return;
        let active = true;
        getWorkspaceSettlement(workspaceId, userId, selectedId).then(response => {
            if (!active) return;
            if (response.success) {
                setDetailState({ id: selectedId, data: response.data });
            } else if (response.errorCode === 'SETTLEMENT_NOT_FOUND') {
                setNotice({ listKey, settlementId: undefined, type: 'error', message: response.message });
                setParams(current => {
                    const next = new URLSearchParams(current);
                    next.delete('settlementId');
                    return next;
                }, { replace: true });
            } else {
                setDetailState({ id: selectedId, error: response.message });
            }
        }).catch(() => {
            if (active) setDetailState({ id: selectedId, error: '정산 상세를 불러오지 못했습니다.' });
        });
        return () => { active = false; };
    }, [workspaceId, userId, selectedId, listKey, reloadDetail, setParams]);

    const list = listState?.key === listKey ? listState : undefined;
    const detailResult = detailState?.id === selectedId ? detailState : undefined;
    const detail = detailResult?.data;
    const activeConfirmation = confirmation?.settlement.settlementId === selectedId ? confirmation : undefined;
    // 취소 후에도 검토한 버전의 확정만 차단하고, 재계산된 새 버전은 다시 확인할 수 있게 합니다.
    const recalculationMessage = staleDraft && staleDraft.settlementId === detail?.settlementId
        && staleDraft.version === detail.version ? staleDraft.message : undefined;
    const blocked = activeConfirmation?.action === 'confirm' && Boolean(recalculationMessage);
    const actionMessage = modalError || (blocked ? recalculationMessage : undefined);
    const detailError = notice?.type === 'error' ? notice.message : recalculationMessage;

    // 긴 확인 목록의 하단에서 실행해도 차단 사유와 후속 조작을 바로 찾을 수 있게 합니다.
    useEffect(() => {
        if (actionMessage) actionError.current?.focus();
    }, [actionMessage]);

    // 목록 재조회 중 상세 안에서 이동했다면 포커스를 되돌리지 않고 선택한 요소만 화면 안에 유지합니다.
    useEffect(() => {
        if (createOpen || activeConfirmation || !list || !detailResult) return;
        const focused = document.activeElement;
        if (focused === detailHeading.current || (detailError && focused === document.body)) {
            detailHeading.current?.scrollIntoView({ block: 'start' });
        } else if (focused !== changeSummary.current && focused?.closest('.settlement-detail')) {
            focused.scrollIntoView({ block: 'nearest' });
        }
    }, [detailError, createOpen, activeConfirmation, list, detailResult]);

    // 재계산은 확정과 별도 동작입니다. 변경 내역을 검토한 뒤에만 다시 확정하도록 합니다.
    useEffect(() => {
        if (changes && document.activeElement === document.body) {
            changeSummary.current?.focus({ preventScroll: true });
            changeSummary.current?.scrollIntoView({ block: 'start' });
        }
    }, [changes]);

    // 삭제 후 목록이 재조회될 때까지 다른 곳으로 이동하지 않은 경우에만 다음 행으로 복귀합니다.
    useEffect(() => {
        const target = deletedRow.current;
        if (!target || !list) return;
        deletedRow.current = null;
        if (selectedId || listKey !== target.key
            || (document.activeElement !== document.body && document.activeElement !== listHeading.current)) return;
        const next = list.data?.page === target.page
            ? listRows.current?.children[target.index]?.querySelector('button')
            : undefined;
        (next ?? listHeading.current)?.focus();
    }, [list, listKey, selectedId]);

    /** 필터를 바꿀 때 페이지를 되돌리고, 선택 변경은 브라우저 이력에 남깁니다. */
    function updateQuery(fields: Record<string, string>, resetPage = false, replace = false) {
        setChanges(undefined);
        setNotice(undefined);
        setParams(current => {
            const next = new URLSearchParams(current);
            if (resetPage) next.delete('page');
            for (const [key, value] of Object.entries(fields)) {
                if (value) next.set(key, value);
                else next.delete(key);
            }
            return next;
        }, { replace });
    }

    function refreshList() {
        setListState(undefined);
        setReloadList(value => value + 1);
    }

    function refreshDetail() {
        setDetailState(undefined);
        setReloadDetail(value => value + 1);
    }

    /** 이동 후 끝난 변경은 현재 목록만 갱신하고 필요한 경우 선택 상세를 다시 조회합니다. */
    function refreshAfterNavigation(settlementId: number) {
        if (readSettlementId(new URLSearchParams(activeLocation.current.search), 'settlementId') === settlementId) {
            refreshDetail();
        }
    }

    /** 검토한 정산에서 충돌이 발생하면 최신 상세를 다시 표시하고 자동 재실행하지 않습니다. */
    function showActionFailure(errorCode: string, message: string) {
        if (errorCode === 'SETTLEMENT_RECALCULATION_REQUIRED' && activeConfirmation?.action === 'confirm') {
            const { settlementId, version } = activeConfirmation.settlement;
            setNotice(undefined);
            setStaleDraft({ settlementId, version, message });
            setChanges(undefined);
            return;
        }
        if (errorCode === 'SETTLEMENT_VERSION_CONFLICT' || errorCode === 'SETTLEMENT_NOT_FOUND'
            || errorCode === 'SETTLEMENT_NOT_DRAFT' || errorCode === 'SETTLEMENT_NOT_CONFIRMED') {
            setConfirmation(undefined);
            setChanges(undefined);
            refreshList();
            refreshDetail();
        } else if (activeConfirmation) {
            setModalError(message);
            return;
        }
        setNotice({ listKey, settlementId: selectedId, type: 'error', message });
    }

    function beginMutation() {
        if (lock.current) return false;
        lock.current = true;
        setSaving(true);
        setModalError('');
        return true;
    }

    function finishMutation() {
        lock.current = false;
        if (mounted.current) setSaving(false);
    }

    /** 제출한 화면에 머무른 경우에만 생성한 초안의 상세를 엽니다. */
    async function createDraft(request: SettlementDraftRequest) {
        if (!beginMutation()) return;
        try {
            const response = await createWorkspaceSettlement(workspaceId, userId, request);
            if (!mounted.current) return;
            if (response.success) refreshList();
            if (activeLocation.current !== location) return;
            if (!response.success) {
                setModalError(response.message);
                if (response.errorCode === 'SETTLEMENT_NO_PAYABLE_TASKS' || response.errorCode === 'SETTLEMENT_TASK_CONFLICT') {
                    setCandidateRevision(value => value + 1);
                }
                return;
            }
            setCreateOpen(false);
            setDetailState({ id: response.data.settlementId, data: response.data });
            updateQuery({ settlementId: String(response.data.settlementId) });
            setNotice({ listKey, settlementId: response.data.settlementId, type: 'success', message: '정산 초안을 생성했습니다.' });
        } catch {
            if (mounted.current && activeLocation.current === location) setModalError('정산을 생성하지 못했습니다. 다시 시도해 주세요.');
        } finally {
            finishMutation();
        }
    }

    /** 선택한 초안을 최신 작업으로 갱신하고 재계산 차이를 별도로 표시합니다. */
    async function recalculate(settlement: SettlementDetail) {
        if (!beginMutation()) return;
        setNotice(undefined);
        try {
            const response = await recalculateWorkspaceSettlement(workspaceId, userId, settlement.settlementId, { expectedVersion: settlement.version });
            if (!mounted.current) return;
            if (response.success) refreshList();
            if (activeLocation.current !== location) {
                if (response.success) refreshAfterNavigation(settlement.settlementId);
                return;
            }
            if (!response.success) {
                showActionFailure(response.errorCode, response.message);
                return;
            }
            setConfirmation(undefined);
            setStaleDraft(undefined);
            setDetailState({ id: settlement.settlementId, data: response.data.settlement });
            setChanges(response.data);
        } catch {
            if (mounted.current && activeLocation.current === location) {
                const message = '재계산하지 못했습니다. 다시 시도해 주세요.';
                if (activeConfirmation) setModalError(message);
                else setNotice({ listKey, settlementId: selectedId, type: 'error', message });
            }
        } finally {
            finishMutation();
        }
    }

    /** 확인 모달을 열 때 본 버전을 사용해 확정·지급 완료·초안 삭제를 실행합니다. */
    async function executeAction(action: Action, settlement: SettlementDetail) {
        if (!beginMutation()) return;
        const args = [workspaceId, userId, settlement.settlementId, { expectedVersion: settlement.version }] as const;
        try {
            const response = await (action === 'delete' ? deleteWorkspaceSettlementDraft(...args).then(result =>
                result.success ? { success: true as const, data: null } : result)
                : action === 'confirm' ? confirmWorkspaceSettlement(...args) : markWorkspaceSettlementPaid(...args));
            if (!mounted.current) return;
            if (response.success) refreshList();
            if (activeLocation.current !== location) {
                if (response.success) refreshAfterNavigation(settlement.settlementId);
                return;
            }
            if (!response.success) {
                showActionFailure(response.errorCode, response.message);
                return;
            }
            setConfirmation(undefined);
            setChanges(undefined);
            if (response.data) setDetailState({ id: settlement.settlementId, data: response.data });
            else {
                const index = list?.data?.items.findIndex(item => item.settlementId === settlement.settlementId) ?? -1;
                deletedRow.current = { key: listKey, page, index };
                setDetailState(undefined);
                updateQuery({ settlementId: '' }, false, true);
            }
            setNotice({ listKey, settlementId: response.data?.settlementId, type: 'success', message: ACTIONS[action].complete });
        } catch {
            if (mounted.current && activeLocation.current === location) setModalError('정산을 변경하지 못했습니다. 다시 시도해 주세요.');
        } finally {
            finishMutation();
        }
    }

    const page = list?.data?.page ?? 1;
    const pageCount = list?.data ? Math.max(1, Math.ceil(list.data.totalCount / list.data.size)) : 1;
    const button = 'project-group-button';
    const primary = `${button} project-group-button--primary`;

    return (
        <section className="workspace-settlement">
            <header className="project-group-header">
                <div><h1>정산 관리</h1><p><strong>{workspaceName}</strong>의 작업자 지급 내역을 관리합니다.</p></div>
                <button className={primary} disabled={saving} type="button" onClick={() => { setModalError(''); setCreateOpen(true); }}>정산 생성</button>
            </header>

            <SettlementFilters workspaceId={workspaceId} userId={userId} query={query} saving={saving}
                onChange={fields => updateQuery(fields, true)} />

            {notice && !selectedId && <FeedbackMessage {...notice} />}
            <h2 ref={listHeading} tabIndex={-1} data-modal-list>정산 목록</h2>
            {!list && <p role="status">정산 목록을 불러오는 중입니다.</p>}
            {list?.error && <div className="settlement-inline-actions"><FeedbackMessage type="error" message={list.error} /><button type="button" className={button} onClick={refreshList}>다시 불러오기</button></div>}
            {list?.data && (list.data.items.length === 0 ? <p className="project-group-section__empty">조회 조건에 맞는 정산이 없습니다.</p> :
                <ul className="settlement-list" aria-label="정산 목록" ref={listRows}>
                    {list.data.items.map(settlement => (
                        <li key={settlement.settlementId}>
                            <div>
                                <strong><SettlementWorker name={settlement.workerName} status={settlement.memberStatus} /></strong>
                                <p>{settlement.periodStart} ~ {settlement.periodEnd} · 작업 {settlement.taskCount}건</p>
                            </div>
                            <strong>{formatMoney(settlement.totalAmount)}원</strong>
                            <SettlementStatusBadge status={settlement.status} />
                            <button className={button} type="button" disabled={saving || selectedId === settlement.settlementId} onClick={() => updateQuery({ settlementId: String(settlement.settlementId) })}>
                                {selectedId === settlement.settlementId ? '선택됨' : '상세 보기'}
                            </button>
                        </li>
                    ))}
                </ul>
            )}
            {pageCount > 1 && <nav className="settlement-inline-actions settlement-pagination" aria-label="정산 목록 페이지">
                <button className={button} type="button" disabled={page === 1 || saving} onClick={() => updateQuery({ page: String(page - 1) })}>이전</button>
                <span>{page} / {pageCount}</span>
                <button className={button} type="button" disabled={page === pageCount || saving} onClick={() => updateQuery({ page: String(page + 1) })}>다음</button>
            </nav>}

            {selectedId && <section className="settlement-detail" aria-label="정산 상세">
                <header className="project-group-section__header">
                    <div><h2 ref={detailHeading} tabIndex={-1} data-modal-detail>정산 상세</h2>
                        {detail && <p><SettlementWorker name={detail.workerName} status={detail.memberStatus} /> · {detail.periodStart} ~ {detail.periodEnd}</p>}
                    </div>
                    <button className={button} type="button" disabled={saving} onClick={() => updateQuery({ settlementId: '' })}>상세 닫기</button>
                </header>
                {notice && <FeedbackMessage {...notice} />}
                {!notice && detailError && !activeConfirmation && <FeedbackMessage type="error" message={detailError} />}
                {!detailResult && <p role="status">정산 상세를 불러오는 중입니다.</p>}
                {detailResult?.error && <div className="settlement-inline-actions"><FeedbackMessage type="error" message={detailResult.error} /><button type="button" className={button} onClick={refreshDetail}>다시 불러오기</button></div>}
                {detail && <>
                    <div className="settlement-inline-actions"><SettlementStatusBadge status={detail.status} /><strong>합계 {formatMoney(detail.totalAmount)}원</strong></div>
                    <div className="settlement-inline-actions">
                        {detail.status === 'DRAFT' && <>
                            <button className={button} type="button" disabled={saving} onClick={() => void recalculate(detail)}>재계산</button>
                            <button className={primary} type="button" disabled={saving || !detail.settlementItems.length || !!recalculationMessage} onClick={() => { setModalError(''); setConfirmation({ action: 'confirm', settlement: detail }); }}>정산 확정</button>
                            <button className={`${button} project-group-button--danger`} type="button" disabled={saving} onClick={() => { setModalError(''); setConfirmation({ action: 'delete', settlement: detail }); }}>초안 삭제</button>
                        </>}
                        {detail.status === 'CONFIRMED' && <button className={primary} type="button" disabled={saving} onClick={() => { setModalError(''); setConfirmation({ action: 'pay', settlement: detail }); }}>지급 완료</button>}
                    </div>
                    {changes?.settlement.settlementId === detail.settlementId && (
                        <div ref={changeSummary} tabIndex={-1}><SettlementChanges changes={changes} /></div>
                    )}
                    <section><h3>포함 작업</h3><SettlementItems items={detail.settlementItems} /></section>
                    <section><h3>상태 이력</h3><SettlementHistory settlement={detail} /></section>
                </>}
            </section>}

            {createOpen && <ModalDialog titleId="settlement-create-title" title="정산 생성" description="기간을 선택하고 지급할 작업자를 지정합니다."
                closeDisabled={saving} onRequestClose={() => { if (!lock.current) setCreateOpen(false); }}>
                <SettlementCreateForm workspaceId={workspaceId} userId={userId} saving={saving} saveError={modalError} candidateRevision={candidateRevision}
                    initialPeriod={{ periodStart: query.periodStart ?? '', periodEnd: query.periodEnd ?? '' }} initialWorker={query.workerMemberId}
                    onCreate={request => void createDraft(request)} onCancel={() => setCreateOpen(false)} />
            </ModalDialog>}

            {activeConfirmation && <ModalDialog titleId="settlement-action-title" title={ACTIONS[activeConfirmation.action].title}
                description={blocked ? '재계산한 내역을 검토한 뒤 다시 확정해 주세요.' : ACTIONS[activeConfirmation.action].help} closeDisabled={saving}
                initialFocus={activeConfirmation.action === 'confirm' ? 'title' : undefined}
                onRequestClose={() => { if (!lock.current) setConfirmation(undefined); }}>
                <div className="project-group-form">
                    {actionMessage && <div ref={actionError} tabIndex={-1}><FeedbackMessage type="error" message={actionMessage} /></div>}
                    <p><strong><SettlementWorker name={activeConfirmation.settlement.workerName} status={activeConfirmation.settlement.memberStatus} /></strong>
                        {' · '}{activeConfirmation.settlement.periodStart} ~ {activeConfirmation.settlement.periodEnd}
                        {!blocked && ` · 작업 ${activeConfirmation.settlement.settlementItems.length}건`}</p>
                    {!blocked && <>
                        {activeConfirmation.action === 'confirm' && <SettlementItems items={activeConfirmation.settlement.settlementItems} linkProjects={false} />}
                        <strong>합계 {formatMoney(activeConfirmation.settlement.totalAmount)}원</strong>
                    </>}
                    <div className="project-group-form__actions">
                        <button className={button} data-autofocus type="button" disabled={saving} onClick={() => setConfirmation(undefined)}>취소</button>
                        <button className={activeConfirmation.action === 'delete' ? `${button} project-group-button--danger` : primary}
                            type="button" disabled={saving} onClick={() => blocked
                                ? void recalculate(activeConfirmation.settlement)
                                : void executeAction(activeConfirmation.action, activeConfirmation.settlement)}>
                            {saving ? '처리 중…' : blocked ? '재계산' : ACTIONS[activeConfirmation.action].title}
                        </button>
                    </div>
                </div>
            </ModalDialog>}
        </section>
    );
}
