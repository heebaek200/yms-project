import type { CSSProperties, ReactNode } from 'react';
import { Link } from 'react-router';

import type { AnalyticsData } from '../../api/rest/finance';
import { FINANCIAL_ENTRY_TYPES } from '../../api/rest/finance';
import { formatMoney, getDecimalSign, roundDecimal } from '../../utils/decimal';

import './AnalyticsResults.css';

type Financial = AnalyticsData['financial'];
type ProjectRow = AnalyticsData['projects'][number];
type ProjectGroupRow = AnalyticsData['projectGroups'][number];

const PROJECT_STATUS_LABELS: Record<string, string> = {
    PLANNING: '준비 중', EDITING: '편집 중', REVIEW: '검수 중',
    UPLOADED: '업로드 완료', CANCELLED: '제작 취소'
};
const GROUP_STATUS_LABELS: Record<string, string> = {
    PLANNING: '준비 중', ACTIVE: '진행 중', COMPLETED: '완료', CANCELLED: '취소'
};
const REVENUE_TYPE_LABELS = Object.fromEntries(
    FINANCIAL_ENTRY_TYPES.REVENUE.map(item => [item.value, item.label])
) as Record<string, string>;

/** 소수 문자열을 정밀도 손실 없이 원화 화면 값으로 표시합니다. */
function formatWon(value: string): string {
    return `${formatMoney(value)}원`;
}

/** 양수 손익에는 부호를 붙이고 0원과 음수는 저장된 부호를 그대로 표시합니다. */
function formatSignedWon(value: string): string {
    return `${getDecimalSign(value) > 0 ? '+' : ''}${formatWon(value)}`;
}

/** 차트 비율에만 사용할 절댓값을 만들며 화면 수치는 원본 소수 문자열로 표시합니다. */
function decimalMagnitude(value: string): number {
    const numeric = Number(value);
    return Number.isFinite(numeric) ? Math.abs(numeric) : 0;
}

/** 0원은 막대를 그리지 않고 나머지는 비교 목록의 공통 축에 대한 실제 비율을 반환합니다. */
function barSize(value: string, maximum: number): string {
    if (getDecimalSign(value) === 0 || maximum === 0) return '0%';
    return `${decimalMagnitude(value) / maximum * 100}%`;
}

/** 금액 부호를 색상 외 텍스트 부호와 함께 표현할 클래스 이름으로 변환합니다. */
function valueTone(value: string): string {
    const sign = getDecimalSign(value);
    return `analytics-value analytics-value--${sign > 0 ? 'positive' : sign < 0 ? 'negative' : 'zero'}`;
}

/** 삭제된 Project는 이름을 보존하되 상세 링크를 생성하지 않습니다. */
function ProjectName({ project }: { project: ProjectRow }) {
    const title = project.deleted && !project.title.startsWith('삭제된 프로젝트 ·')
        ? `삭제된 프로젝트 · ${project.title}` : project.title;
    return project.deleted
        ? <strong className="analytics-deleted-source">{title}</strong>
        : <strong><Link to={`/projects/${project.projectId}`}>{title}</Link></strong>;
}

/** 분석 단위별 합산 범위와 그룹 직접 금액의 포함 여부를 설명합니다. */
function ScopeNotice({ data }: { data: AnalyticsData }) {
    const directExcluded = data.scopeType === 'PROJECT_GROUP'
        && data.projectGroups.some(group => !group.directFinancial.includedInTotals);
    return (
        <p className="analytics-scope-notice">
            <strong>{data.scopeType === 'PROJECT' ? 'Project 기준' : 'ProjectGroup 기준'}</strong>
            <span>
                {data.scopeType === 'PROJECT'
                    ? '필터에 맞는 Project 자체를 합산하며 그룹 미소속 Project도 포함합니다.'
                    : '필터에 맞는 그룹 소속 Project를 합산하며 그룹 미소속 Project는 제외합니다.'}
                {data.scopeType === 'PROJECT_GROUP' && (directExcluded
                    ? ' Channel 필터로 그룹 직접 금액은 합계에서 제외되어 아래에 별도 표시됩니다.'
                    : ' 그룹 직접 금액은 각 그룹과 상단 합계에 한 번 포함됩니다.')}
            </span>
        </p>
    );
}

/** 실제 재무 합계 다섯 항목을 같은 카드 순서로 표시합니다. */
function FinancialSummary({ financial }: { financial: Financial }) {
    const items: Array<{ label: string; value: ReactNode; className?: string }> = [
        { label: '실제 비용', value: formatWon(financial.actualCost) },
        { label: '실제 수익', value: formatWon(financial.actualRevenue) },
        { label: '손익', value: formatSignedWon(financial.profit), className: valueTone(financial.profit) },
        { label: 'ROI', value: financial.roi === null ? '해당 없음' : `${roundDecimal(financial.roi, 1)}%` },
        { label: '수익 / 비용 배수', value: financial.revenueCostRatio === null ? '해당 없음' : `${roundDecimal(financial.revenueCostRatio, 2)}배` }
    ];
    return (
        <section className="analytics-summary" aria-label="재무 요약">
            {items.map(item => <article key={item.label} className="analytics-summary__card">
                <span>{item.label}</span><strong className={item.className}>{item.value}</strong>
            </article>)}
        </section>
    );
}

/** 실제 비용과 수익을 같은 축의 막대와 숫자로 비교합니다. */
function CostRevenueChart({ financial }: { financial: Financial }) {
    const rows = [
        { label: '실제 비용', value: financial.actualCost, tone: 'cost' },
        { label: '실제 수익', value: financial.actualRevenue, tone: 'revenue' }
    ];
    const maximum = Math.max(...rows.map(row => decimalMagnitude(row.value)), 0);
    return (
        <figure className="analytics-chart" aria-labelledby="analytics-cost-revenue-title">
            <figcaption id="analytics-cost-revenue-title">실제 비용·수익 비교</figcaption>
            <div className="analytics-bar-list">
                {rows.map(row => <div key={row.label} className="analytics-bar-row">
                    <span>{row.label}</span>
                    <div className="analytics-bar-track" aria-hidden="true"><span
                        className={`analytics-bar analytics-bar--${row.tone}${getDecimalSign(row.value) < 0 ? ' analytics-bar--negative' : ''}`}
                        style={{ '--analytics-bar-size': barSize(row.value, maximum) } as CSSProperties}
                    /></div>
                    <strong className={valueTone(row.value)}>{formatWon(row.value)}</strong>
                </div>)}
            </div>
        </figure>
    );
}

/** 수익 유형별 금액을 구성 막대와 텍스트 목록으로 함께 표시합니다. */
function RevenueComposition({ data }: { data: AnalyticsData }) {
    const totalMagnitude = data.revenueByType.reduce((sum, item) => sum + decimalMagnitude(item.amount), 0);
    const hasRevenue = data.revenueByType.some(item => getDecimalSign(item.amount) !== 0);
    const accessibleSummary = data.revenueByType.map(item =>
        `${REVENUE_TYPE_LABELS[item.revenueType] ?? item.revenueType} ${formatWon(item.amount)}`
    ).join(', ');
    return (
        <figure className="analytics-chart" aria-labelledby="analytics-revenue-composition-title">
            <figcaption id="analytics-revenue-composition-title">실제 수익 유형 구성</figcaption>
            {!hasRevenue ? <p className="analytics-chart__empty">실제 수익 없음 · 0원</p> : <>
                <div className="analytics-composition" role="img" aria-label={accessibleSummary}>
                    {data.revenueByType.map((item, index) => getDecimalSign(item.amount) === 0 ? null : <span
                        key={item.revenueType}
                        className={`analytics-composition__segment analytics-composition__segment--${index % 6}${getDecimalSign(item.amount) < 0 ? ' analytics-composition__segment--negative' : ''}`}
                        style={{ '--analytics-segment-size': `${decimalMagnitude(item.amount) / totalMagnitude * 100}%` } as CSSProperties}
                    />)}
                </div>
                <ul className="analytics-legend">{data.revenueByType.map((item, index) => <li key={item.revenueType}>
                    <span className={`analytics-legend__marker analytics-composition__segment--${index % 6}`} aria-hidden="true" />
                    <span>{REVENUE_TYPE_LABELS[item.revenueType] ?? item.revenueType}</span>
                    <strong className={valueTone(item.amount)}>{formatWon(item.amount)}</strong>
                </li>)}</ul>
            </>}
        </figure>
    );
}

/** 한 비교 행의 비용·수익을 동일 축으로 표시하고 손익은 숫자로 보존합니다. */
function ComparisonAmounts({ financial, maximum }: { financial: Financial; maximum: number }) {
    return <div className="analytics-comparison-amounts">
        {([['비용', financial.actualCost], ['수익', financial.actualRevenue]] as const).map(([label, value]) =>
            <div key={label} className={`analytics-mini-bar${label === '수익' ? ' analytics-mini-bar--revenue' : ''}`}>
                <span>{label}</span><i aria-hidden="true"><b style={{ '--analytics-bar-size': barSize(value, maximum) } as CSSProperties} /></i><strong>{formatWon(value)}</strong>
            </div>)}
        <p>손익 <strong className={valueTone(financial.profit)}>{formatSignedWon(financial.profit)}</strong></p>
    </div>;
}

/** 현재 분석 단위의 Project 또는 ProjectGroup 재무 비교 행을 표시합니다. */
function UnitComparison({ data }: { data: AnalyticsData }) {
    const projects = data.projects.filter(project => !project.deleted);
    const rows = data.scopeType === 'PROJECT' ? projects : data.projectGroups;
    const maximum = Math.max(...rows.flatMap(row => [
        decimalMagnitude(row.financial.actualCost),
        decimalMagnitude(row.financial.actualRevenue)
    ]), 0);
    const hasRows = data.scopeType === 'PROJECT' ? projects.length > 0 : data.projectGroups.length > 0;
    return <section className="analytics-subsection" aria-labelledby="analytics-unit-comparison-title">
        <SubsectionHeader id="analytics-unit-comparison-title" title={data.scopeType === 'PROJECT' ? '프로젝트별 비교' : '프로젝트 그룹별 비교'}
            description="모든 행의 비용과 수익은 같은 원 단위 축을 사용하며 손익은 부호와 숫자로 표시합니다." />
        {!hasRows ? <p className="analytics-empty">비교할 분석 대상이 없습니다.</p> : <ul className="analytics-comparison-list">
            {data.scopeType === 'PROJECT' ? projects.map(project => <li key={project.projectId} className="analytics-comparison-card">
                <div className="analytics-comparison-card__header"><div><ProjectName project={project} /><span>{project.channelName} · {PROJECT_STATUS_LABELS[project.status] ?? project.status}</span></div>{project.archived && <span className="analytics-badge">보관</span>}</div>
                <ComparisonAmounts financial={project.financial} maximum={maximum} />
            </li>) : data.projectGroups.map(group => <li key={group.projectGroupId} className="analytics-comparison-card">
                <div className="analytics-comparison-card__header"><div><strong><Link to={`/project-groups/${group.projectGroupId}`}>{group.name}</Link></strong><span>{GROUP_STATUS_LABELS[group.status] ?? group.status}</span></div><span className="analytics-badge">Project {data.projects.filter(project => project.projectGroupId === group.projectGroupId && !project.deleted).length}개</span></div>
                <ComparisonAmounts financial={group.financial} maximum={maximum} />
            </li>)}
        </ul>}
    </section>;
}

/** 공통 하위 영역 제목과 구현 계약 설명을 표시합니다. */
function SubsectionHeader({ id, title, description }: { id: string; title: string; description: string }) {
    return <div className="analytics-subsection__header"><div><h3 id={id}>{title}</h3><p>{description}</p></div></div>;
}

/** ProjectGroup 직접 금액의 그룹별 값과 합계 포함 여부를 표시합니다. */
function GroupDirectFinancial({ groups }: { groups: ProjectGroupRow[] }) {
    if (groups.length === 0) return null;
    return <section className="analytics-subsection" aria-labelledby="analytics-direct-financial-title">
        <SubsectionHeader id="analytics-direct-financial-title" title="그룹별 직접 금액" description="필터 기간의 직접 비용·수익이며 Channel 필터 적용 여부에 따라 합계 포함 상태를 구분합니다." />
        <ul className="analytics-direct-list">{groups.map(group => <li key={group.projectGroupId}>
            <div><strong><Link to={`/project-groups/${group.projectGroupId}`}>{group.name}</Link></strong><span className={`analytics-badge ${group.directFinancial.includedInTotals ? 'analytics-badge--complete' : 'analytics-badge--excluded'}`}>{group.directFinancial.includedInTotals ? '합계 포함' : '필터 합계 제외'}</span></div>
            <dl><div><dt>직접 비용</dt><dd>{formatWon(group.directFinancial.actualCost)}</dd></div><div><dt>직접 수익</dt><dd>{formatWon(group.directFinancial.actualRevenue)}</dd></div></dl>
        </li>)}</ul>
    </section>;
}

/** Project 재무 출처를 표시하며 삭제된 행은 링크 없는 과거 출처로 보존합니다. */
function ProjectFinancialRows({ projects, maximum }: { projects: ProjectRow[]; maximum: number }) {
    if (projects.length === 0) return <p className="analytics-empty">표시할 Project 재무 출처가 없습니다.</p>;
    return <ul className="analytics-source-list">{projects.map(project => <li key={project.projectId} className={project.deleted ? 'analytics-source-list__deleted' : undefined}>
        <div><ProjectName project={project} /><span>{project.channelName} · {PROJECT_STATUS_LABELS[project.status] ?? project.status}{project.archived ? ' · 보관' : ''}</span></div>
        <ComparisonAmounts financial={project.financial} maximum={maximum} />
    </li>)}</ul>;
}

/** 분석 결과에 포함된 Project별 재무 출처를 단위에 맞춰 그룹화합니다. */
function FinancialSources({ data }: { data: AnalyticsData }) {
    const maximum = Math.max(...data.projects.flatMap(project => [
        decimalMagnitude(project.financial.actualCost),
        decimalMagnitude(project.financial.actualRevenue)
    ]), 0);
    return <section className="analytics-subsection" aria-labelledby="analytics-financial-sources-title">
        <SubsectionHeader id="analytics-financial-sources-title" title="Project별 재무 출처" description="모든 Project의 비용·수익은 같은 원 단위 축으로 비교합니다. 삭제된 Project는 출처로만 표시하며 상세 화면으로 연결하지 않습니다." />
        {data.scopeType === 'PROJECT' ? <ProjectFinancialRows projects={data.projects} maximum={maximum} /> : <div className="analytics-source-groups">{data.projectGroups.map(group => {
            const projects = data.projects.filter(project => project.projectGroupId === group.projectGroupId);
            return <article key={group.projectGroupId}><header><h4><Link to={`/project-groups/${group.projectGroupId}`}>{group.name}</Link></h4><span>{projects.filter(project => !project.deleted).length}개 포함</span></header><ProjectFinancialRows projects={projects} maximum={maximum} /></article>;
        })}</div>}
    </section>;
}

/** 결과의 주요 구역 제목과 데이터 범위 설명을 표시합니다. */
function SectionHeader({ id, title, description }: { id: string; title: string; description: string }) {
    return <div className="analytics-section__header"><div><h2 id={id}>{title}</h2><p>{description}</p></div></div>;
}

/** SCR-12의 실제 재무 합계와 귀속별 내역을 표시합니다. */
export default function AnalyticsResults({ data }: { data: AnalyticsData }) {
    return <div className="analytics-results">
        <ScopeNotice data={data} />
        <FinancialSummary financial={data.financial} />
        <section className="analytics-section" aria-labelledby="analytics-financial-title">
            <SectionHeader id="analytics-financial-title" title="재무 비교" description="완료한 작업의 비용과 실제 등록한 비용·수익을 비교합니다." />
            <div className="analytics-chart-grid"><CostRevenueChart financial={data.financial} /><RevenueComposition data={data} /></div>
            <UnitComparison data={data} />
            {data.scopeType === 'PROJECT_GROUP' && <GroupDirectFinancial groups={data.projectGroups} />}
            <FinancialSources data={data} />
        </section>
    </div>;
}
