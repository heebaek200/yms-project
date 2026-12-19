import { useEffect, useMemo, useRef, useState, type SubmitEvent } from 'react';
import { Link, useBlocker, useSearchParams } from 'react-router';

import {
    createFinancialEntry, FINANCE_SCOPE_LABELS, FINANCE_TARGET_KEYS, FINANCIAL_ENTRY_TYPES,
    listFinancialEntries, listFinancialTargets, updateFinancialEntry, voidFinancialEntry,
    type FinanceScope, type FinanceTargetOption, type FinancialEntry,
    type FinancialEntryKind
} from '../api/rest/finance';
import FeedbackMessage from '../components/common/FeedbackMessage';
import FilterCard from '../components/common/FilterCard';
import FinancialForm from '../components/finance/FinancialForm';
import { EMPTY_FINANCIAL_FORM, type FinancialFormValues } from '../components/finance/financialFormFields';
import ModalDialog from '../components/common/ModalDialog';
import { useAuth } from '../contexts/AuthContext';
import { useWorkspace } from '../hooks/useWorkspace';
import { isConfirmedNavigation, registerUnsavedChangesGuard } from '../navigation/unsavedChangesGuard';
import { formatMoney, toEditableMoneyValue } from '../utils/decimal';
import { financeTargetId, readFinanceQuery } from './financeQuery';

import './ProjectGroupPage.css';
import './FinancePage.css';

const KINDS = [
    { value: 'EXPENSE', tab: 'expenses', label: '비용' },
    { value: 'REVENUE', tab: 'revenues', label: '수익' }
] as const;
const SCOPES = Object.entries(FINANCE_SCOPE_LABELS) as [FinanceScope, string][];
const DISCARD_MESSAGE = '저장하지 않은 변경사항이 있습니다. 입력을 취소할까요?';

type FormErrors = Partial<Record<keyof FinancialFormValues | 'target', string>>;
type Draft = FinancialFormValues & { scopeType: FinanceScope; targetId: number | null };
type Editor = { kind: FinancialEntryKind; entry: FinancialEntry | null; initial: Draft; draft: Draft };
type Feedback = { type: 'success' | 'error'; message: string };
type Results = { items: FinancialEntry[]; totalCount: number; page: number; size: number };

/** 제작팀과 로그인 사용자마다 폼 및 조회 상태를 초기화합니다. */
export default function FinancePage() {
    const { currentWorkspace } = useWorkspace();
    const { user } = useAuth();
    if (!currentWorkspace || !user) return null;
    return <FinanceWorkspace key={`${currentWorkspace.workspaceId}:${user.userId}`} workspaceId={currentWorkspace.workspaceId} workspaceName={currentWorkspace.name} userId={user.userId} />;
}

/** 직접 비용·수익을 조회하고, 기존 그룹 상세와 같은 항목을 수정합니다. */
function FinanceWorkspace({ workspaceId, workspaceName, userId }: { workspaceId: number; workspaceName: string; userId: number }) {
    const [params, setParams] = useSearchParams();
    const kindMeta = KINDS.find(item => item.tab === params.get('tab')) ?? KINDS[0];
    const { value: kind, label, tab } = kindMeta;
    const typeParam = kind === 'EXPENSE' ? 'expenseType' : 'revenueType';
    const query = useMemo(() => readFinanceQuery(params, typeParam), [params, typeParam]);
    const filterScope = query.scopeType;
    const filterTargetId = financeTargetId(query);
    const [results, setResults] = useState<Results | null>(null);
    const [targets, setTargets] = useState<FinanceTargetOption[]>([]);
    const [targetsLoading, setTargetsLoading] = useState(true);
    const [listError, setListError] = useState('');
    const [targetError, setTargetError] = useState('');
    const [loading, setLoading] = useState(true);
    const [reload, setReload] = useState(0);
    const [reloadTargets, setReloadTargets] = useState(0);
    const [editor, setEditor] = useState<Editor | null>(null);
    const [errors, setErrors] = useState<FormErrors>({});
    const [modalError, setModalError] = useState<string | null>(null);
    const [feedback, setFeedback] = useState<Feedback | null>(null);
    const [saving, setSaving] = useState(false);
    const formRef = useRef<HTMLFormElement>(null);
    const pageHeading = useRef<HTMLHeadingElement>(null);
    const listRows = useRef<HTMLUListElement>(null);
    const editedRow = useRef<{ query: typeof query; entryId: number; page: number; index: number } | null>(null);
    const lock = useRef(false);
    const dirty = !!editor && JSON.stringify(editor.draft) !== JSON.stringify(editor.initial);
    const draft = editor?.draft;
    const targetLookupPending = targetsLoading || Boolean(targetError);
    const targetDescription = targetsLoading ? 'finance-target-loading'
        : targetError ? 'finance-target-retry' : errors.target ? 'finance-target-error' : undefined;
    const draftTargets = targets.filter(target => target.scopeType === draft?.scopeType && !target.deleted);
    const selectedTarget = draftTargets.find(target => target.id === draft?.targetId);

    const blocker = useBlocker(({ currentLocation, nextLocation }) => (
        (dirty || lock.current) && !isConfirmedNavigation()
        && (currentLocation.pathname !== nextLocation.pathname || currentLocation.search !== nextLocation.search)
    ));

    useEffect(() => {
        if (blocker.state !== 'blocked') return;
        if (!lock.current && window.confirm(DISCARD_MESSAGE)) {
            setEditor(null);
            blocker.proceed();
        } else {
            blocker.reset();
        }
    }, [blocker]);

    useEffect(() => registerUnsavedChangesGuard(() => {
        if (lock.current || (dirty && !window.confirm(DISCARD_MESSAGE))) return false;
        setEditor(null);
        return true;
    }), [dirty]);

    useEffect(() => {
        let cancelled = false;
        setTargetError('');
        listFinancialTargets(workspaceId, userId).then(response => {
            if (cancelled) return;
            if (response.success) setTargets(response.data);
            else setTargetError(response.message);
        }).catch(() => {
            if (!cancelled) setTargetError('귀속 대상을 불러오지 못했습니다.');
        }).finally(() => {
            if (!cancelled) setTargetsLoading(false);
        });
        return () => { cancelled = true; };
    }, [workspaceId, userId, reloadTargets]);

    useEffect(() => {
        let cancelled = false;
        setLoading(true);
        setResults(null);
        setListError('');
        listFinancialEntries(workspaceId, userId, kind, query).then(response => {
            if (cancelled) return;
            if (response.success) setResults(response.data);
            else setListError(response.message);
        }).catch(() => {
            if (!cancelled) setListError('목록을 불러오지 못했습니다.');
        }).finally(() => {
            if (!cancelled) setLoading(false);
        });
        return () => { cancelled = true; };
    }, [workspaceId, userId, kind, query, reload]);

    // 재조회로 교체된 수정 버튼을 항목 ID로 찾고 조회 중 사용자가 선택한 필터와 포커스는 보존합니다.
    useEffect(() => {
        const target = editedRow.current;
        if (!target || loading) return;
        editedRow.current = null;
        if (query !== target.query || (document.activeElement !== document.body && document.activeElement !== pageHeading.current)) return;

        const index = results?.items.findIndex(item => item.entryId === target.entryId) ?? -1;
        // 귀속이나 유형 변경으로 현재 필터에서 빠지면 같은 페이지의 다음 행으로 이동합니다.
        const next = index >= 0 ? index : results?.page === target.page ? target.index : -1;
        const button = listRows.current?.children[next]?.querySelector<HTMLButtonElement>('button:not(:disabled)');
        (button ?? pageHeading.current)?.focus();
    }, [loading, query, results]);

    /** 조회 상태를 주소에 남기고 새 필터의 결과를 첫 페이지부터 표시합니다. */
    function nextParams(next: Record<string, string>, keepPage = false) {
        const updated = new URLSearchParams(params);
        if (!keepPage) updated.delete('page');
        for (const [key, value] of Object.entries(next)) {
            if (value) updated.set(key, value);
            else updated.delete(key);
        }
        return updated;
    }

    function setFilters(next: Record<string, string>, keepPage = false) {
        setFeedback(null);
        setParams(nextParams(next, keepPage));
    }

    /** 대상 조회 시점과 관계없이 현재 필터 또는 항목의 귀속을 폼에 유지합니다. */
    function openEditor(entry?: FinancialEntry) {
        const initial: Draft = {
            ...(entry ? { entryType: entry.entryType, amount: toEditableMoneyValue(entry.amount), occurredOn: entry.occurredOn, memo: entry.memo ?? '' } : EMPTY_FINANCIAL_FORM),
            scopeType: entry?.scopeType ?? filterScope ?? 'WORKSPACE',
            targetId: entry ? financeTargetId(entry) : filterTargetId
        };
        setErrors({});
        setModalError(null);
        setFeedback(null);
        setEditor({ kind, entry: entry ?? null, initial, draft: initial });
    }

    function changeDraft(change: Partial<Draft>) {
        setEditor(current => current && { ...current, draft: { ...current.draft, ...change } });
        setErrors(current => {
            const updated = { ...current };
            for (const key of Object.keys(EMPTY_FINANCIAL_FORM) as (keyof FinancialFormValues)[]) {
                if (key in change) delete updated[key];
            }
            if ('scopeType' in change || 'targetId' in change) delete updated.target;
            return updated;
        });
    }

    function closeEditor() {
        if (!lock.current && (!dirty || window.confirm(DISCARD_MESSAGE))) setEditor(null);
    }

    /** 모달에 입력한 값을 유지하면서 귀속 대상 조회만 재시도합니다. */
    function retryTargets() {
        setTargetsLoading(true);
        setTargetError('');
        setReloadTargets(value => value + 1);
    }

    /** 귀속 변경을 확인한 뒤 비용·수익을 저장하고 현재 목록을 갱신합니다. */
    async function save(event: SubmitEvent<HTMLFormElement>) {
        event.preventDefault();
        if (!editor || lock.current) return;
        const { draft, entry } = editor;
        if (draft.scopeType !== 'WORKSPACE' && targetLookupPending) return;
        const nextTarget = draft.scopeType === 'WORKSPACE' ? workspaceName : selectedTarget?.name;
        if (!nextTarget) {
            setErrors({ target: '현재 제작팀의 귀속 대상을 선택해 주세요.' });
            window.requestAnimationFrame(() => formRef.current?.querySelector<HTMLElement>('[name="finance-target"]')?.focus());
            return;
        }
        const scopeChanged = entry && (entry.scopeType !== draft.scopeType || financeTargetId(entry) !== draft.targetId);
        if (scopeChanged && !window.confirm(`귀속 대상을 변경할까요?\n이전 · ${entry.scopeType === 'WORKSPACE' ? workspaceName : entry.targetName}\n새 대상 · ${nextTarget}`)) return;
        const { scopeType, targetId, ...fields } = draft;
        const targetKey = scopeType === 'WORKSPACE' ? null : FINANCE_TARGET_KEYS[scopeType];
        const request = { ...fields, scopeType, ...(targetKey ? { [targetKey]: targetId } : {}) };

        lock.current = true;
        setSaving(true);
        setErrors({});
        setModalError(null);
        try {
            const response = entry
                ? await updateFinancialEntry(workspaceId, userId, editor.kind, entry.entryId, request, entry.version)
                : await createFinancialEntry(workspaceId, userId, editor.kind, request);
            if (!response.success) {
                if (response.errorCode.includes('CONFLICT')) {
                    setEditor(null);
                    setFeedback({ type: 'error', message: response.message });
                    setReload(value => value + 1);
                    return;
                }
                const fields: FormErrors = {};
                for (const error of response.errors ?? []) {
                    if (error.field === 'target' || Object.hasOwn(EMPTY_FINANCIAL_FORM, error.field)) {
                        fields[error.field as keyof FormErrors] = error.reason;
                    }
                }
                setErrors(fields);
                if (!Object.keys(fields).length) setModalError(response.message);
                window.requestAnimationFrame(() => formRef.current?.querySelector<HTMLElement>('[aria-invalid="true"]')?.focus());
                return;
            }
            if (entry && results) {
                editedRow.current = {
                    query, entryId: entry.entryId, page: results.page,
                    index: results.items.findIndex(item => item.entryId === entry.entryId)
                };
            }
            setEditor(null);
            setFeedback({ type: 'success', message: response.message ?? '항목을 저장했습니다.' });
            setReload(value => value + 1);
        } catch {
            setModalError('저장하지 못했습니다. 잠시 후 다시 시도해 주세요.');
        } finally {
            lock.current = false;
            setSaving(false);
        }
    }

    /** 무효 처리한 항목은 합계에서 제외하고 이력 조회에 남깁니다. */
    async function voidEntry(entry: FinancialEntry) {
        if (lock.current || !window.confirm(`이 ${label} 항목을 무효 처리할까요? 이력은 남고 합계에서 제외됩니다.`)) return;
        lock.current = true;
        setSaving(true);
        setFeedback(null);
        try {
            const response = await voidFinancialEntry(workspaceId, userId, entry.kind, entry.entryId, entry.version);
            setFeedback(response.success
                ? { type: 'success', message: response.message ?? '항목을 무효 처리했습니다.' }
                : { type: 'error', message: response.message });
            if (response.success || response.errorCode.includes('CONFLICT')) setReload(value => value + 1);
        } catch {
            setFeedback({ type: 'error', message: '무효 처리하지 못했습니다. 잠시 후 다시 시도해 주세요.' });
        } finally {
            lock.current = false;
            setSaving(false);
        }
    }

    const page = results?.page ?? 1;
    const pageCount = Math.max(1, Math.ceil((results?.totalCount ?? 0) / (results?.size ?? 20)));
    const filterTargets = targets.filter(target => target.scopeType === filterScope);
    const canChooseTarget = filterScope && filterScope !== 'WORKSPACE';

    return (
        <section className="finance-page">
            <header className="finance-page__header">
                <div>
                    <h1 ref={pageHeading} tabIndex={-1}>비용·수익</h1>
                    <p><strong>{workspaceName}</strong>의 실제 비용과 수익을 관리합니다.</p>
                    {kind === 'REVENUE' && <p>조회수 기반 예상 수익은 콘텐츠 탭에서 확인할 수 있습니다.</p>}
                </div>
                <button type="button" className="project-group-button project-group-button--primary" disabled={saving} onClick={() => openEditor()}>{label} 등록</button>
            </header>
            <nav aria-label="비용·수익 메뉴" className="finance-tabs">
                {KINDS.map(item => (
                    <Link key={item.tab}
                        to={{ search: tab === item.tab ? params.toString() : nextParams({ tab: item.tab, expenseType: '', revenueType: '' }).toString() }}
                        aria-current={tab === item.tab ? 'page' : undefined}
                        onClick={() => { if (tab !== item.tab) setFeedback(null); }}
                    >{item.label}</Link>
                ))}
            </nav>

            <FilterCard label={`${label} 필터`} onReset={() => {
                setFeedback(null);
                setParams(tab === 'revenues' ? { tab } : {});
            }}>
                <label className="project-group-field"><span>기간 시작</span><input type="date" value={query.startDate ?? ''} onChange={event => setFilters({ startDate: event.target.value })} /></label>
                <label className="project-group-field"><span>기간 종료</span><input type="date" value={query.endDate ?? ''} onChange={event => setFilters({ endDate: event.target.value })} /></label>
                <label className="project-group-field"><span>{label} 유형</span><select value={query.entryType ?? ''} onChange={event => setFilters({ [typeParam]: event.target.value })}>
                    <option value="">전체</option>
                    {FINANCIAL_ENTRY_TYPES[kind].map(type => <option key={type.value} value={type.value}>{type.label}</option>)}
                </select></label>
                <label className="project-group-field"><span>귀속 단위</span><select value={filterScope ?? ''} onChange={event => setFilters({ scopeType: event.target.value, channelId: '', projectGroupId: '', projectId: '' })}>
                    <option value="">전체</option>
                    {SCOPES.map(([value, name]) => <option key={value} value={value}>{name}</option>)}
                </select></label>
                {canChooseTarget && <label className="project-group-field"><span>귀속 대상</span><select value={filterTargetId ?? ''} onChange={event => setFilters({ [FINANCE_TARGET_KEYS[filterScope]]: event.target.value })}>
                    <option value="">전체</option>
                    {filterTargetId !== null && !filterTargets.some(target => target.id === filterTargetId) && <option value={filterTargetId}>지정된 대상</option>}
                    {filterTargets.map(target => <option key={target.id} value={target.id}>{target.name}</option>)}
                </select></label>}
                <label className="project-group-field"><span>상태</span><select value={query.status} onChange={event => setFilters({ status: event.target.value })}>
                    <option value="ACTIVE">유효</option>
                    <option value="VOIDED">무효</option>
                    <option value="ALL">전체</option>
                </select></label>
            </FilterCard>

            {feedback && <FeedbackMessage {...feedback} />}
            {targetError && !editor && <div className="finance-page__retry"><FeedbackMessage type="error" message={targetError} /><button className="project-group-button" type="button" onClick={retryTargets}>귀속 대상 다시 불러오기</button></div>}
            {loading && <p role="status">{label} 목록을 불러오는 중입니다.</p>}
            {listError && <div className="finance-page__retry"><FeedbackMessage type="error" message={listError} /><button className="project-group-button" type="button" onClick={() => setReload(value => value + 1)}>다시 불러오기</button></div>}
            {results && (results.items.length ? (
                <ul ref={listRows} className="finance-list">
                    {results.items.map(entry => (
                        <li key={entry.entryId} className="finance-entry" data-voided={entry.status === 'VOIDED'}>
                            <div>
                                <div className="finance-entry__title">
                                    <strong>{FINANCIAL_ENTRY_TYPES[kind].find(type => type.value === entry.entryType)?.label ?? entry.entryType}</strong>
                                    <span className="finance-entry__status">{entry.status === 'ACTIVE' ? '유효' : '무효'}</span>
                                </div>
                                <p>{entry.occurredOn} · {FINANCE_SCOPE_LABELS[entry.scopeType]} · {entry.scopeType === 'WORKSPACE' ? workspaceName : entry.targetName}</p>
                                {entry.memo && <p>{entry.memo}</p>}
                            </div>
                            <strong className="finance-entry__amount">{formatMoney(entry.amount)}원</strong>
                            {entry.status === 'ACTIVE' && <div className="finance-entry__actions">
                                {!entry.targetDeleted && <button type="button" className="project-group-button project-group-button--small" disabled={saving} onClick={() => openEditor(entry)}>수정</button>}
                                <button type="button" className="project-group-button project-group-button--small project-group-button--danger" disabled={saving} onClick={() => void voidEntry(entry)}>무효 처리</button>
                            </div>}
                        </li>
                    ))}
                </ul>
            ) : <p className="project-group-section__empty">조회 조건에 맞는 {label}이 없습니다.</p>)}
            {pageCount > 1 && <nav className="finance-pagination" aria-label={`${label} 목록 페이지`}>
                <button className="project-group-button" type="button" disabled={page === 1} onClick={() => setFilters({ page: String(page - 1) }, true)}>이전</button>
                <span>{page} / {pageCount}</span>
                <button className="project-group-button" type="button" disabled={page === pageCount} onClick={() => setFilters({ page: String(page + 1) }, true)}>다음</button>
            </nav>}
            {editor && draft && (
                <ModalDialog titleId="finance-editor-title" title={`${label} ${editor.entry ? '수정' : '등록'}`}
                    description={workspaceName} closeDisabled={saving} onRequestClose={closeEditor}>
                    <FinancialForm formRef={formRef} kind={editor.kind} values={draft} errors={errors} isSubmitting={saving} modalError={modalError}
                        isSubmitDisabled={draft.scopeType !== 'WORKSPACE' && targetLookupPending}
                        onChange={(field, value) => changeDraft({ [field]: value })} onCancel={closeEditor} onSubmit={save}>
                        <div className="project-group-form__dates">
                            <label className="project-group-field">
                                <span>귀속 단위 <em>필수</em></span>
                                <select required value={draft.scopeType} disabled={saving}
                                    onChange={event => changeDraft({ scopeType: event.target.value as FinanceScope, targetId: null })}>
                                    {SCOPES.map(([value, name]) => <option key={value} value={value}>{name}</option>)}
                                </select>
                            </label>
                            {draft.scopeType !== 'WORKSPACE' && (
                                <label className="project-group-field">
                                    <span>귀속 대상 <em>필수</em></span>
                                    <select required name="finance-target" value={selectedTarget?.id ?? ''}
                                        disabled={saving || targetLookupPending} aria-invalid={Boolean(errors.target)}
                                        aria-describedby={targetDescription}
                                        onChange={event => changeDraft({ targetId: Number(event.target.value) || null })}>
                                        <option value="">선택</option>
                                        {draftTargets.map(target => <option key={target.id} value={target.id}>{target.name}</option>)}
                                    </select>
                                    {targetsLoading && <small id="finance-target-loading" role="status">귀속 대상을 불러오는 중입니다.</small>}
                                    {errors.target && <small id="finance-target-error" role="alert">{errors.target}</small>}
                                </label>
                            )}
                        </div>
                        {draft.scopeType !== 'WORKSPACE' && targetError && (
                            <div className="finance-page__retry" id="finance-target-retry">
                                <FeedbackMessage type="error" message={targetError} />
                                <button className="project-group-button" type="button" onClick={retryTargets}>다시 불러오기</button>
                            </div>
                        )}
                    </FinancialForm>
                </ModalDialog>
            )}
        </section>
    );
}
