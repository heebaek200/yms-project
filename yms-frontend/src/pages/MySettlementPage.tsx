import { useEffect, useRef, useState } from 'react';
import { useLocation, useSearchParams } from 'react-router';
import { getMySettlement, listMySettlements, type MySettlementDetail, type MySettlementPageData } from '../api/settlements/mySettlements';
import type { ApiResponse } from '../api/types';
import FilterResetButton from '../components/common/FilterResetButton';
import { SettlementItems, SettlementStatusBadge } from '../components/settlements/SettlementDetails';
import { useAuth } from '../contexts/AuthContext';
import { useWorkspace } from '../hooks/useWorkspace';
import { shouldFocusNotificationTarget } from '../navigation/notificationNavigationHistory';
import { readSettlementId, readSettlementQuery } from '../routes/settlementQuery';
import { formatMoney } from '../utils/decimal';
import './ProjectGroupPage.css';
import './WorkspaceSettlementPage.css';

const amountLabel = { DRAFT: '지급 예정액', CONFIRMED: '지급 대기 금액', PAID: '지급 완료 금액' };
const button = 'project-group-button';

/** 제작팀이나 계정이 바뀌면 이전 개인 정산 응답을 폐기합니다. */
export default function MySettlementPage() {
    const { currentWorkspace } = useWorkspace();
    const { user } = useAuth();
    if (!user || currentWorkspace?.myRole !== 'MEMBER') return null;
    return <MySettlements key={user.userId + ':' + currentWorkspace.workspaceId} workspaceId={currentWorkspace.workspaceId} />;
}

/** 목록 필터와 상세 선택을 독립된 URL 상태로 복원합니다. */
function MySettlements({ workspaceId }: { workspaceId: number }) {
    const location = useLocation();
    const [params, setParams] = useSearchParams();
    const { status, periodStart, periodEnd, page } = readSettlementQuery(params);
    const selected = params.get('settlementId');
    const notificationFocusKey = shouldFocusNotificationTarget(location.state)
        ? location.key
        : undefined;
    function update(key: string, value: string, resetPage = false) {
        setParams(current => {
            const next = new URLSearchParams(current);
            if (resetPage) next.delete('page');
            if (value) next.set(key, value);
            else next.delete(key);
            return next;
        });
    }
    function reset() {
        setParams(current => {
            const next = new URLSearchParams(current);
            for (const key of ['periodStart', 'periodEnd', 'status', 'page']) next.delete(key);
            return next;
        });
    }
    return <section className="workspace-settlement">
        <header className="project-group-header"><h1>내 정산</h1></header>
        <div className="settlement-filters" aria-label="내 정산 필터">
            <label className="project-group-field"><span>시작일</span><input type="date" value={periodStart ?? ''} onChange={e => update('periodStart', e.target.value, true)} /></label>
            <label className="project-group-field"><span>종료일</span><input type="date" value={periodEnd ?? ''} onChange={e => update('periodEnd', e.target.value, true)} /></label>
            <label className="project-group-field"><span>상태</span><select value={status ?? ''} onChange={e => update('status', e.target.value, true)}>
                <option value="">전체</option><option value="DRAFT">초안</option><option value="CONFIRMED">확정</option><option value="PAID">지급 완료</option>
            </select></label>
            <FilterResetButton onClick={reset} />
        </div>
        <MyList key={JSON.stringify([periodStart, periodEnd, status, page])} workspaceId={workspaceId} query={{ periodStart, periodEnd, status, page }}
            selectedId={readSettlementId(params, 'settlementId')} onSelect={id => update('settlementId', String(id))} onPage={n => update('page', String(n))} />
        {selected !== null && <MyDetail key={selected} workspaceId={workspaceId} id={readSettlementId(params, 'settlementId')}
            notificationFocusKey={notificationFocusKey} close={() => update('settlementId', '')} />}
    </section>;
}

type ListQuery = Parameters<typeof listMySettlements>[1];

/** 본인 목록과 페이지 이동을 표시합니다. 상세 선택은 목록을 다시 조회하지 않습니다. */
function MyList({ workspaceId, query, selectedId, onSelect, onPage }: {
    workspaceId: number; query: ListQuery; selectedId?: number; onSelect: (id: number) => void; onPage: (page: number) => void;
}) {
    const [result, setResult] = useState<ApiResponse<MySettlementPageData>>();
    const { periodStart, periodEnd, page, status } = query;
    const [revision, retry] = useState(0);
    useEffect(() => {
        let active = true;
        listMySettlements(workspaceId, { periodStart, periodEnd, page, status }).then(response => {
            if (active) setResult(response);
        }).catch(() => {
            if (active) setResult({ success: false, errorCode: 'NETWORK_ERROR', errors: null, message: '정산 목록을 불러오지 못했습니다.' });
        });
        return () => { active = false; };
    }, [workspaceId, periodStart, periodEnd, page, status, revision]);
    if (!result) return <p role="status">정산 목록을 불러오는 중입니다.</p>;
    if (!result.success) return <div><p role="alert">{result.message}</p><button className={button} onClick={() => { setResult(undefined); retry(n => n + 1); }}>다시 불러오기</button></div>;
    const data = result.data;
    if (!data.items.length) return <p className="project-group-section__empty">조회 조건에 맞는 내 정산이 없습니다.</p>;
    const pages = Math.ceil(data.totalCount / data.size);
    return <><ul className="settlement-list" aria-label="내 정산 목록">{data.items.map(row => <li key={row.settlementId}>
        <div><strong>{row.periodStart} ~ {row.periodEnd}</strong><p>작업 {row.taskCount}건</p></div>
        <strong>{amountLabel[row.status]} {formatMoney(row.totalAmount)}원</strong><SettlementStatusBadge status={row.status} />
        <button className={button} disabled={selectedId === row.settlementId} onClick={() => onSelect(row.settlementId)}>{selectedId === row.settlementId ? '선택됨' : '상세 보기'}</button>
    </li>)}</ul>
        {pages > 1 && <nav className="settlement-inline-actions settlement-pagination" aria-label="내 정산 페이지">
            <button className={button} disabled={data.page === 1} onClick={() => onPage(data.page - 1)}>이전</button>
            <span>{data.page} / {pages}</span>
            <button className={button} disabled={data.page === pages} onClick={() => onPage(data.page + 1)}>다음</button>
        </nav>}
    </>;
}

/** 알림·직접 링크에서 진입한 정산의 상태와 작업별 금액을 표시합니다. */
function MyDetail({ workspaceId, id, notificationFocusKey, close }: {
    workspaceId: number;
    id?: number;
    notificationFocusKey?: string;
    close: () => void;
}) {
    const [result, setResult] = useState<ApiResponse<MySettlementDetail>>();
    const [revision, retry] = useState(0);
    const heading = useRef<HTMLHeadingElement>(null);
    useEffect(() => { heading.current?.focus(); }, []);
    // 같은 정산을 다시 연 알림은 상세 스냅샷을 다시 조회하지 않고 제목 포커스만 복원합니다.
    useEffect(() => {
        if (notificationFocusKey) heading.current?.focus();
    }, [notificationFocusKey]);
    useEffect(() => {
        if (!id) return;
        let active = true;
        getMySettlement(workspaceId, id).then(response => { if (active) setResult(response); }).catch(() => {
            if (active) setResult({ success: false, errorCode: 'NETWORK_ERROR', errors: null, message: '정산 상세를 불러오지 못했습니다.' });
        });
        return () => { active = false; };
    }, [workspaceId, id, revision]);
    const detail = result?.success ? result.data : null;
    return <section className="settlement-detail" aria-label="내 정산 상세">
        <header className="project-group-section__header"><h2 tabIndex={-1} ref={heading}>정산 상세</h2><button className={button} onClick={close}>닫기</button></header>
        {!id && <p role="alert">조회할 수 없는 정산입니다.</p>}
        {id && !result && <p role="status">정산 상세를 불러오는 중입니다.</p>}
        {result && !result.success && <div><p role="alert">{result.message}</p>{result.errorCode === 'NETWORK_ERROR' && <button className={button} onClick={() => { setResult(undefined); retry(n => n + 1); }}>다시 불러오기</button>}</div>}
        {detail && <><div><SettlementStatusBadge status={detail.status} /><p>{detail.periodStart} ~ {detail.periodEnd}</p>
            <strong>{amountLabel[detail.status]} {formatMoney(detail.totalAmount)}원</strong></div>
            <SettlementItems items={detail.settlementItems} linkProjects={false} /></>}
    </section>;
}
