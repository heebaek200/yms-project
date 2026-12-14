import { useEffect, useState, type SubmitEvent } from 'react';
import { listSettlementCandidates } from '../../api/settlements/settlements';
import type { SettlementCandidate, SettlementDraftRequest, SettlementPeriod } from '../../types/settlement';
import { formatMoney } from '../../utils/decimal';
import FeedbackMessage from '../common/FeedbackMessage';
import { SettlementWorker } from './SettlementDetails';

type Props = {
    workspaceId: number;
    userId: number;
    initialPeriod: SettlementPeriod;
    initialWorker?: number;
    saving: boolean;
    saveError: string;
    candidateRevision: number;
    onCreate: (request: SettlementDraftRequest) => void;
    onCancel: () => void;
};

/** 기간에 정산할 작업이 있는 작업자만 선택할 수 있는 초안 생성 폼입니다. */
export default function SettlementCreateForm({ workspaceId, userId, initialPeriod, initialWorker, saving, saveError, candidateRevision, onCreate, onCancel }: Props) {
    const [period, setPeriod] = useState(initialPeriod);
    const [workerId, setWorkerId] = useState(initialWorker);
    const [result, setResult] = useState<{ key: string; items: SettlementCandidate[]; error?: string }>();
    const [reload, setReload] = useState(0);
    const completePeriod = Boolean(period.periodStart && period.periodEnd);
    const validRange = completePeriod && period.periodStart <= period.periodEnd;
    const rangeError = completePeriod && !validRange;
    const key = `${period.periodStart}:${period.periodEnd}:${reload}:${candidateRevision}`;
    const current = result?.key === key ? result : undefined;
    const candidate = current?.items.find(item => item.workerMemberId === workerId);
    const workerDescription = validRange && (!current?.items.length || candidate)
        ? 'settlement-worker-status' : undefined;

    useEffect(() => {
        if (!validRange) return;
        let active = true;
        listSettlementCandidates(workspaceId, userId, period).then(response => {
            if (!active) return;
            if (response.success) {
                setResult({ key, items: response.data });
                setWorkerId(selected => response.data.some(item => item.workerMemberId === selected) ? selected : undefined);
            } else {
                setResult({ key, items: [], error: response.message });
            }
        }).catch(() => {
            if (active) setResult({ key, items: [], error: '정산할 작업자를 불러오지 못했습니다.' });
        });
        return () => { active = false; };
    }, [workspaceId, userId, period, validRange, key]);

    /** 기간이 달라지면 이전 작업자 선택을 제거해 새 후보를 검토하도록 합니다. */
    function changeDate(field: keyof SettlementPeriod, value: string) {
        setWorkerId(undefined);
        setPeriod(current => ({ ...current, [field]: value }));
    }

    /** 현재 기간의 후보 목록에서 선택한 작업자만 초안 생성에 사용합니다. */
    function submit(event: SubmitEvent<HTMLFormElement>) {
        event.preventDefault();
        if (candidate && !saving) onCreate({ ...period, workerMemberId: candidate.workerMemberId });
    }

    return (
        <form className="project-group-form" onSubmit={submit}>
            {saveError && <FeedbackMessage type="error" message={saveError} />}
            <div className="project-group-form__dates">
                <label className="project-group-field">
                    <span>시작일 <em>필수</em></span>
                    <input data-autofocus type="date" required disabled={saving} value={period.periodStart}
                        aria-invalid={rangeError} aria-describedby={rangeError ? 'settlement-period-error' : undefined}
                        onChange={event => changeDate('periodStart', event.target.value)} />
                </label>
                <label className="project-group-field">
                    <span>종료일 <em>필수</em></span>
                    <input type="date" required disabled={saving} value={period.periodEnd}
                        aria-invalid={rangeError} aria-describedby={rangeError ? 'settlement-period-error' : undefined}
                        onChange={event => changeDate('periodEnd', event.target.value)} />
                </label>
            </div>
            {rangeError && <div id="settlement-period-error">
                <FeedbackMessage type="error" message="시작일은 종료일보다 늦을 수 없습니다." />
            </div>}
            <label className="project-group-field"><span>작업자 <em>필수</em></span>
                <select value={candidate?.workerMemberId ?? ''} disabled={saving || !current?.items.length} required
                    aria-describedby={workerDescription}
                    onChange={event => setWorkerId(Number(event.target.value) || undefined)}>
                    <option value="">선택</option>
                    {current?.items.map(item => <option key={item.workerMemberId} value={item.workerMemberId}>
                        <SettlementWorker name={item.workerName} status={item.memberStatus} />
                    </option>)}
                </select>
            </label>
            {validRange && !current && <p id="settlement-worker-status" role="status">지급 대상 작업자를 불러오는 중입니다.</p>}
            {current?.error && <div className="settlement-inline-actions">
                <div id="settlement-worker-status"><FeedbackMessage type="error" message={current.error} /></div>
                <button type="button" className="project-group-button" onClick={() => setReload(value => value + 1)}>다시 불러오기</button>
            </div>}
            {current && !current.error && !current.items.length && <p id="settlement-worker-status" role="status">이 기간에 정산할 작업이 없습니다.</p>}
            {candidate && <p id="settlement-worker-status" role="status">지급 대상 {candidate.taskCount}건 · {formatMoney(candidate.totalAmount)}원</p>}
            <div className="project-group-form__actions">
                <button type="button" className="project-group-button" onClick={onCancel} disabled={saving}>취소</button>
                <button type="submit" className="project-group-button project-group-button--primary" disabled={!candidate || saving}>{saving ? '생성 중…' : '초안 생성'}</button>
            </div>
        </form>
    );
}
