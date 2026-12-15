import { useEffect, useMemo, useRef, useState, type KeyboardEvent as ReactKeyboardEvent } from 'react';
import { getWorkspaceMemberPage, type WorkspaceMemberPageRequest } from '../../api/workspaces/members';
import type { WorkspaceListPage } from '../../api/workspaces/workspaceListPage';
import type { SettlementListQuery } from '../../types/settlement';
import type { WorkspaceMember } from '../../types/workspaceSettings';
import CompositionSafeSearchInput from '../common/CompositionSafeSearchInput';
import FilterCard from '../common/FilterCard';
import { SettlementWorker } from './SettlementDetails';
import './SettlementFilters.css';

type SettlementFiltersProps = {
    workspaceId: number;
    userId: number;
    query: SettlementListQuery;
    saving: boolean;
    onChange: (fields: Record<string, string>) => void;
};

type WorkerResult = {
    request: WorkspaceMemberPageRequest;
    data?: WorkspaceListPage<WorkspaceMember>;
    error?: string;
};

/** 검색 페이지와 URL의 선택 멤버를 독립적으로 조회하며 이전 조건의 응답은 표시하지 않습니다. */
function useWorkerPage(workspaceId: number, userId: number, request?: WorkspaceMemberPageRequest) {
    const [result, setResult] = useState<WorkerResult>();
    const [revision, setRevision] = useState(0);
    useEffect(() => {
        if (!request) return;
        let active = true;
        getWorkspaceMemberPage(workspaceId, request, userId).then(response => {
            if (!active) return;
            setResult(response.success ? { request, data: response.data } : { request, error: response.message });
        }).catch(() => {
            if (active) setResult({ request, error: '작업자를 불러오지 못했습니다.' });
        });
        return () => { active = false; };
    }, [workspaceId, userId, request, revision]);

    const current = request && result?.request === request ? result : undefined;
    return {
        data: current?.data,
        error: current?.error,
        retry() {
            setResult(undefined);
            setRevision(value => value + 1);
        }
    };
}

/** 작업자 후보의 검색어·페이지와 정산 목록에 적용한 작업자 ID를 분리합니다. */
export default function SettlementFilters({ workspaceId, userId, query, saving, onChange }: SettlementFiltersProps) {
    const [open, setOpen] = useState(false);
    const [keyword, setKeyword] = useState('');
    const [page, setPage] = useState(1);
    const [active, setActive] = useState(-1);
    const region = useRef<HTMLDivElement>(null);
    const field = useRef<HTMLLabelElement>(null);
    const selectedId = query.workerMemberId;
    const searchRequest = useMemo<WorkspaceMemberPageRequest | undefined>(() =>
        open ? { status: 'ALL', keyword, page, size: 5 } : undefined, [open, keyword, page]);
    const selectedRequest = useMemo<WorkspaceMemberPageRequest | undefined>(() =>
        selectedId ? { status: 'ALL', workspaceMemberId: selectedId } : undefined, [selectedId]);
    const search = useWorkerPage(workspaceId, userId, searchRequest);
    const selection = useWorkerPage(workspaceId, userId, selectedRequest);
    const selected = selection.data?.items[0];
    const workers = search.data?.items ?? [];
    const current = search.data?.page ?? page;
    const pages = search.data ? Math.ceil(search.data.totalCount / search.data.size) : 0;
    const button = 'project-group-button';

    // 후보 탐색이 끝나면 고정 헤더 뒤에 가려진 검색창을 다시 보이게 합니다.
    useEffect(() => {
        const input = field.current?.control;
        if (!input || document.activeElement !== input) return;
        const target = open && active >= 0 ? document.getElementById(`worker-option-${active}`) : input;
        target?.scrollIntoView({ block: 'nearest' });
    }, [active, open, page]);

    /** 필터 선택 없이 검색창만 닫으면 현재 정산 조건은 유지합니다. */
    function closeSearch() {
        setOpen(false);
        setKeyword('');
        setPage(1);
        setActive(-1);
    }

    // blur에서 결과를 접으면 아래 목록이 위로 밀려 사용자가 누른 버튼의 click이 취소됩니다.
    useEffect(() => {
        if (!open) return;
        const dismissOutside = (event: MouseEvent | KeyboardEvent) => {
            if (event instanceof KeyboardEvent && event.key !== 'Tab') return;
            if (region.current && !event.composedPath().includes(region.current)) closeSearch();
        };
        document.addEventListener('click', dismissOutside);
        document.addEventListener('keyup', dismissOutside);
        return () => {
            document.removeEventListener('click', dismissOutside);
            document.removeEventListener('keyup', dismissOutside);
        };
    }, [open]);

    /** 작업자 선택 또는 전체 해제 시에만 정산 목록 조회 조건을 변경합니다. */
    function choose(worker?: WorkspaceMember) {
        field.current?.control?.focus();
        closeSearch();
        if (worker?.workspaceMemberId !== selectedId) {
            onChange({ workerMemberId: worker ? String(worker.workspaceMemberId) : '' });
        }
    }

    /** 페이지 버튼이 사라져도 검색창에서 키보드로 다음 선택을 이어갈 수 있도록 합니다. */
    function movePage(next: number) {
        if (next < 1 || next > pages) return;
        field.current?.control?.focus();
        setActive(-1);
        setPage(next);
    }

    /** 조합 중 Enter는 한글 입력에 맡기고, 후보 목록은 화살표와 Enter로 선택합니다. */
    function navigate(event: ReactKeyboardEvent<HTMLInputElement>) {
        if (event.nativeEvent.isComposing) return;
        if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
            event.preventDefault();
            setOpen(true);
            setActive(index => event.key === 'ArrowDown'
                ? Math.min(workers.length, index + 1)
                : index < 0 ? workers.length : Math.max(0, index - 1));
        } else if (open && event.key === 'Enter') {
            event.preventDefault();
            if (active === 0 || active > 0 && workers[active - 1]) choose(workers[active - 1]);
        } else if (open && (event.key === 'PageUp' || event.key === 'PageDown')) {
            event.preventDefault();
            movePage(current + (event.key === 'PageUp' ? -1 : 1));
        }
    }

    return <div ref={region} className="settlement-search" onKeyDown={event => {
        if (open && event.key === 'Escape' && !event.nativeEvent.isComposing) {
            event.preventDefault();
            field.current?.control?.focus();
            closeSearch();
        }
    }}>
        <FilterCard label="정산 필터" resetDisabled={saving} onReset={() => {
            closeSearch();
            onChange({ periodStart: '', periodEnd: '', workerMemberId: '', status: '' });
        }}>
            <label><span>시작일</span><input type="date" disabled={saving} value={query.periodStart ?? ''}
                onChange={event => onChange({ periodStart: event.target.value })} /></label>
            <label><span>종료일</span><input type="date" disabled={saving} value={query.periodEnd ?? ''}
                onChange={event => onChange({ periodEnd: event.target.value })} /></label>
            <label ref={field}>
                <span>작업자 이름 검색</span>
                <CompositionSafeSearchInput value={keyword} disabled={saving} role="combobox" autoComplete="off"
                    placeholder={selected?.name ?? (selectedId ? '선택한 작업자' : '전체')}
                    aria-expanded={open} aria-autocomplete="list" aria-controls={open ? 'worker-results' : undefined}
                    aria-describedby={selectedId ? 'selected-worker' : undefined}
                    aria-activedescendant={open && active >= 0 ? `worker-option-${active}` : undefined}
                    onFocus={() => setOpen(true)} onClick={() => setOpen(true)} onKeyDown={navigate}
                    onValueChange={value => { setOpen(true); setKeyword(value); setPage(1); setActive(-1); }} />
            </label>
            <label><span>상태</span><select value={query.status ?? ''} disabled={saving} onChange={event => onChange({ status: event.target.value })}>
                <option value="">전체</option><option value="DRAFT">초안</option><option value="CONFIRMED">확정</option><option value="PAID">지급 완료</option>
            </select></label>
        </FilterCard>
        {selectedId && <div className="settlement-inline-actions" id="selected-worker">
            <span role="status">선택한 작업자 · {selected
                ? <SettlementWorker name={selected.name} status={selected.status} />
                : selection.error ?? (selection.data ? '현재 제작팀에서 찾을 수 없습니다.' : '불러오는 중…')}</span>
            {selection.error && <button className={button} type="button" onClick={selection.retry}>다시 불러오기</button>}
            <button className={button} type="button" disabled={saving} onClick={() => choose()}>작업자 선택 해제</button>
        </div>}
        {open && <section className="settlement-search__results paper-card" aria-label="작업자 검색 결과">
            {!search.data && !search.error && <span role="status">작업자를 검색하고 있습니다.</span>}
            {search.error && <div className="settlement-inline-actions">
                <span role="alert">{search.error}</span>
                <button type="button" className={button} onClick={search.retry}>작업자 다시 불러오기</button>
            </div>}
            {search.data && !workers.length && <span role="status">검색 결과가 없습니다.</span>}
            <div id="worker-results" role="listbox" aria-label="작업자 선택">
                {[undefined, ...workers].map((worker, index) => (
                    <button key={worker?.workspaceMemberId ?? 'all'} id={`worker-option-${index}`}
                        type="button" tabIndex={-1} role="option" disabled={saving}
                        aria-selected={worker?.workspaceMemberId === selectedId} data-active={active === index}
                        onMouseDown={event => event.preventDefault()} onClick={() => choose(worker)}>
                        {worker ? <SettlementWorker name={worker.name} status={worker.status} /> : '전체'}
                    </button>
                ))}
            </div>
            {pages > 1 && <nav className="settlement-inline-actions" aria-label="작업자 검색 결과 페이지">
                <button type="button" className={button} disabled={current <= 1} onClick={() => movePage(current - 1)}>이전</button>
                <span aria-live="polite">{current} / {pages}</span>
                <button type="button" className={button} disabled={current >= pages} onClick={() => movePage(current + 1)}>다음</button>
            </nav>}
        </section>}
    </div>;
}
