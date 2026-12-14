import type { SettlementDetail, SettlementItem, SettlementMemberStatus, SettlementRecalculation, SettlementStatus } from '../../types/settlement';
import { formatMoney } from '../../utils/decimal';
import { Link } from 'react-router';

const timestampFormat = new Intl.DateTimeFormat('ko-KR', {
    timeZone: 'Asia/Seoul', dateStyle: 'medium', timeStyle: 'short'
});
const completionDate = new Intl.DateTimeFormat('ko-KR', { timeZone: 'Asia/Seoul', dateStyle: 'medium' });

/** 정산 상태를 관리자와 개인 화면에서 쓸 수 있는 배지로 표시합니다. */
export function SettlementStatusBadge({ status }: { status: SettlementStatus }) {
    const labels = { DRAFT: '초안', CONFIRMED: '확정', PAID: '지급 완료' };
    return <span className="settlement-badge" data-status={status}>{labels[status]}</span>;
}

/** 이탈한 작업자의 상태를 이름과 함께 표시합니다. */
export function SettlementWorker({ name, status }: { name: string; status: SettlementMemberStatus }) {
    return <>{name}{status === 'LEFT' && ' · 탈퇴'}{status === 'REMOVED' && ' · 제외됨'}</>;
}

/** 작업별 프로젝트 출처와 금액을 표시하며 삭제된 프로젝트의 링크를 숨깁니다. */
export function SettlementItems({ items, linkProjects = true }: { items: SettlementItem[]; linkProjects?: boolean }) {
    if (!items.length) return <p>정산할 작업이 없습니다.</p>;
    return (
        <ul className="settlement-items">
            {items.map(item => (
                <li key={item.taskId}>
                    <div>
                        <strong>{item.taskTypeName}</strong>
                        <p>
                            {item.projectDeleted ? `삭제된 프로젝트 · ${item.projectTitle}`
                                : linkProjects ? <Link to={`/projects/${item.projectId}`}>{item.projectTitle}</Link> : item.projectTitle}
                        </p>
                    </div>
                    <time dateTime={item.completedAt}>{completionDate.format(new Date(item.completedAt))}</time>
                    <strong>{formatMoney(item.amountSnapshot)}원</strong>
                </li>
            ))}
        </ul>
    );
}

/** 정산 헤더의 처리자와 시각에서 상태 이력을 구성합니다. */
export function SettlementHistory({ settlement }: { settlement: SettlementDetail }) {
    const entries = [
        { label: '초안 생성', at: settlement.createdAt, name: settlement.createdByName },
        { label: '확정', at: settlement.confirmedAt, name: settlement.confirmedByName },
        { label: '지급 완료', at: settlement.paidAt, name: settlement.paidByName }
    ];
    return (
        <ol className="settlement-history">
            {entries.map(entry => entry.at && (
                <li key={entry.label}>
                    <strong>{entry.label}</strong> · {entry.name} · <time dateTime={entry.at}>{timestampFormat.format(new Date(entry.at))}</time>
                </li>
            ))}
        </ol>
    );
}

/** 다시 계산한 내역을 작업별 추가·제외와 지급액 차이로 표시합니다. */
export function SettlementChanges({ changes }: { changes: SettlementRecalculation }) {
    return (
        <section className="settlement-changes" aria-label="재계산 결과">
            <h3>재계산 결과</h3>
            <p>합계 {formatMoney(changes.previousTotalAmount)}원 → {formatMoney(changes.settlement.totalAmount)}원</p>
            {!!changes.addedItems.length && <section><h4>추가된 작업</h4><SettlementItems items={changes.addedItems} /></section>}
            {!!changes.removedItems.length && <section><h4>제외된 작업</h4><SettlementItems items={changes.removedItems} /></section>}
            {!!changes.amountChanges.length && (
                <section>
                    <h4>금액이 바뀐 작업</h4>
                    <ul>
                        {changes.amountChanges.map(change => {
                            const task = changes.settlement.settlementItems.find(item => item.taskId === change.taskId);
                            return <li key={change.taskId}>{task?.projectTitle} · {task?.taskTypeName} · {formatMoney(change.previousAmount)}원 → {formatMoney(change.currentAmount)}원</li>;
                        })}
                    </ul>
                </section>
            )}
            {!changes.addedItems.length && !changes.removedItems.length && !changes.amountChanges.length && <p>포함 작업과 지급액에 변경이 없습니다.</p>}
        </section>
    );
}
