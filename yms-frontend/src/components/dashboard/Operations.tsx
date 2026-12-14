import { useEffect, useState } from 'react';

import {
    getDashboardOperations,
    type DashboardOperationsData
} from '../../api/dashboard/operations';
import { PROJECT_STATUS_LABELS } from '../../projectStatuses';
import FeedbackMessage from '../common/FeedbackMessage';

import './Operations.css';

type StatusDistributionRow = DashboardOperationsData['statusDistribution'][number];
type ProjectProgressRow = DashboardOperationsData['projectProgress'][number];
type WorkerLoadRow = DashboardOperationsData['workerLoad'][number];

type DashboardOperationsProps = {
    workspaceId: number;
    userId: number;
    onAccessDenied: () => void;
};

type OperationsResult =
    | { status: 'loading' }
    | { status: 'success'; data: DashboardOperationsData }
    | { status: 'error'; message: string };

const COUNT_FORMATTER = new Intl.NumberFormat('ko-KR');
const PERCENT_FORMATTER = new Intl.NumberFormat('ko-KR', {
    maximumFractionDigits: 2
});

/** 계약상 두 자리까지인 비율을 불필요한 후행 소수점 없이 표시합니다. */
function formatPercent(value: number) {
    return `${PERCENT_FORMATTER.format(value)}%`;
}

/** 방어적으로 비율을 시각 막대 범위 안에 제한하되 숫자 표시는 원래 값을 유지합니다. */
function percentWidth(value: number) {
    return `${Math.min(100, Math.max(0, value))}%`;
}

/** 상태별 Project 건수와 전체 대비 비율을 색상 없이도 읽을 수 있는 막대로 표시합니다. */
function StatusDistribution({ rows }: { rows: StatusDistributionRow[] }) {
    const total = rows.reduce((sum, row) => sum + row.count, 0);

    return (
        <section
            className="dashboard-operations-panel"
            aria-labelledby="dashboard-status-distribution-title"
        >
            <h3 id="dashboard-status-distribution-title">프로젝트 상태 분포</h3>

            {total === 0 ? (
                <p className="dashboard-operations-empty">프로젝트 없음</p>
            ) : (
                <ul className="dashboard-operations-bars">
                    {rows.map(row => {
                        const percentage = row.count / total * 100;

                        return (
                            <li key={row.status}>
                                <div className="dashboard-operations-bar__label">
                                    <span>{PROJECT_STATUS_LABELS[row.status]}</span>
                                    <span>
                                        <strong>{COUNT_FORMATTER.format(row.count)}</strong>개
                                        {' · '}{formatPercent(percentage)}
                                    </span>
                                </div>
                                <div
                                    className="dashboard-operations-bar__track"
                                    aria-hidden="true"
                                >
                                    <span style={{ width: percentWidth(percentage) }} />
                                </div>
                            </li>
                        );
                    })}
                </ul>
            )}
        </section>
    );
}

/** Project별 완료 수, 전체 수와 null·0을 구분한 진척률을 함께 표시합니다. */
function ProjectProgress({ rows }: { rows: ProjectProgressRow[] }) {
    return (
        <section
            className="dashboard-operations-panel"
            aria-labelledby="dashboard-project-progress-title"
        >
            <h3 id="dashboard-project-progress-title">프로젝트 진척률</h3>

            {rows.length === 0 ? (
                <p className="dashboard-operations-empty">
                    표시할 프로젝트가 없습니다.
                </p>
            ) : (
                <ul className="dashboard-project-progress-list">
                    {rows.map(row => (
                        <li key={row.projectId}>
                            <div className="dashboard-project-progress__identity">
                                <strong>{row.title}</strong>
                                <span className="dashboard-operations-badge">
                                    {PROJECT_STATUS_LABELS[row.status]}
                                </span>
                            </div>
                            <div className="dashboard-project-progress__summary">
                                <span>
                                    완료 {COUNT_FORMATTER.format(row.completedTaskCount)}
                                    {' / '}전체 {COUNT_FORMATTER.format(row.totalTaskCount)}
                                </span>
                                <strong>
                                    {row.progressPercent === null
                                        ? '작업 없음'
                                        : formatPercent(row.progressPercent)}
                                </strong>
                            </div>
                            {row.progressPercent !== null && (
                                <div
                                    className="dashboard-operations-bar__track"
                                    aria-hidden="true"
                                >
                                    <span style={{ width: percentWidth(row.progressPercent) }} />
                                </div>
                            )}
                        </li>
                    ))}
                </ul>
            )}
        </section>
    );
}

/** 작업자별 미완료 배정과 그중 진행 중인 작업 수를 표로 제공합니다. */
function WorkerLoad({ rows }: { rows: WorkerLoadRow[] }) {
    return (
        <section
            className="dashboard-operations-panel"
            aria-labelledby="dashboard-worker-load-title"
        >
            <h3 id="dashboard-worker-load-title">작업자별 업무량</h3>

            {rows.length === 0 ? (
                <p className="dashboard-operations-empty">미완료 배정 없음</p>
            ) : (
                <table className="dashboard-worker-load-table">
                    <caption className="dashboard-operations-sr-only">
                        작업자별 미완료 배정 및 진행 중 작업 건수
                    </caption>
                    <thead>
                        <tr>
                            <th scope="col">작업자</th>
                            <th scope="col">미완료 배정</th>
                            <th scope="col">진행 중</th>
                        </tr>
                    </thead>
                    <tbody>
                        {rows.map(row => (
                            <tr key={row.workspaceMemberId}>
                                <th scope="row">{row.name}</th>
                                <td>{COUNT_FORMATTER.format(row.assignedTaskCount)}건</td>
                                <td>{COUNT_FORMATTER.format(row.inProgressTaskCount)}건</td>
                            </tr>
                        ))}
                    </tbody>
                </table>
            )}
        </section>
    );
}

/**
 * 현재 제작팀 운영 지표를 관리자용 Dashboard 하단에 표시합니다.
 * 제작팀·사용자 변경과 재시도마다 이전 요청을 폐기하고 최신 결과만 반영합니다.
 */
export default function DashboardOperations({
    workspaceId,
    userId,
    onAccessDenied
}: DashboardOperationsProps) {
    const [attempt, setAttempt] = useState(0);
    const [result, setResult] = useState<OperationsResult>({ status: 'loading' });

    useEffect(() => {
        let isCurrentRequest = true;

        setResult({ status: 'loading' });

        void getDashboardOperations(workspaceId, userId).then(response => {
            if (!isCurrentRequest) return;

            if (!response.success && (
                response.errorCode === 'FORBIDDEN_WORKSPACE_ACCESS'
                || response.errorCode === 'FORBIDDEN_WORKSPACE_ADMIN'
            )) {
                onAccessDenied();
                return;
            }

            setResult(response.success
                ? { status: 'success', data: response.data }
                : { status: 'error', message: response.message });
        }).catch(error => {
            if (!isCurrentRequest) return;
            console.error(error);
            setResult({
                status: 'error',
                message: '제작팀 운영 현황을 불러오지 못했습니다.'
            });
        });

        return () => {
            isCurrentRequest = false;
        };
    }, [attempt, onAccessDenied, userId, workspaceId]);

    return (
        <section
            className="dashboard-operations"
            aria-labelledby="dashboard-operations-title"
            aria-busy={result.status === 'loading' || undefined}
        >
            <header className="dashboard-operations__header">
                <h2 id="dashboard-operations-title">제작팀 운영 현황</h2>
                <p>일정 필터와 별도로 현재 제작팀 전체를 집계합니다.</p>
            </header>

            {result.status === 'loading' && (
                <p className="dashboard-operations-state" role="status">
                    제작팀 운영 현황을 불러오는 중입니다.
                </p>
            )}
            {result.status === 'error' && (
                <div className="dashboard-operations-state dashboard-operations-state--error">
                    <FeedbackMessage type="error" message={result.message} />
                    <button
                        type="button"
                        className="dashboard-operations__retry"
                        onClick={() => setAttempt(value => value + 1)}
                    >
                        다시 시도
                    </button>
                </div>
            )}
            {result.status === 'success' && (
                <div className="dashboard-operations__grid">
                    <StatusDistribution rows={result.data.statusDistribution} />
                    <ProjectProgress rows={result.data.projectProgress} />
                    <WorkerLoad rows={result.data.workerLoad} />
                </div>
            )}
        </section>
    );
}
