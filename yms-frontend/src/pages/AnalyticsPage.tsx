import { useCallback, useEffect, useMemo, useState } from 'react';
import { useSearchParams } from 'react-router';
import {
    getWorkspaceAnalytics, listAnalyticsTargets,
    type AnalyticsQuery, type AnalyticsTargets
} from '../api/rest/finance';
import type { ApiResponse } from '../api/types';
import AnalyticsResults from '../components/analytics/AnalyticsResults';
import FeedbackMessage from '../components/common/FeedbackMessage';
import FilterCard from '../components/common/FilterCard';
import { useAuth } from '../contexts/AuthContext';
import { useWorkspace } from '../hooks/useWorkspace';
import { PROJECT_STATUS_LABELS } from '../projectStatuses';
import { hasInvalidAnalyticsFilters, readAnalyticsQuery, writeAnalyticsQuery } from '../routes/analyticsQuery';
import type { ProjectStatus } from '../types/projectGroup';

import '../components/project-groups/ProjectAreaControls.css';
import './AnalyticsPage.css';

type LoadResult<T> = { data: T; error?: never } | { data?: never; error: string };
type Loader<T> = () => Promise<ApiResponse<T>>;
type TargetOption = { id: number; label: string };

/** 조건을 바꾸거나 재시도하면 이전 결과를 즉시 숨기고 완료된 최신 요청만 반영합니다. */
function useAnalyticsLoad<T>(load: Loader<T> | null, failureMessage: string) {
    const [attempt, setAttempt] = useState(0);
    const [completed, setCompleted] = useState<{ load: Loader<T>; attempt: number; result: LoadResult<T> }>();

    useEffect(() => {
        if (!load) return;
        let cancelled = false;
        void load().then(response => {
            if (!cancelled) {
                setCompleted({
                    load,
                    attempt,
                    result: response.success ? { data: response.data } : { error: response.message }
                });
            }
        }).catch(() => {
            if (!cancelled) setCompleted({ load, attempt, result: { error: failureMessage } });
        });
        return () => { cancelled = true; };
    }, [load, attempt, failureMessage]);

    return {
        result: completed?.load === load && completed?.attempt === attempt ? completed.result : undefined,
        retry: () => setAttempt(value => value + 1)
    };
}

/** 제작팀별 선택 목록에서 삭제·보관 처리된 프로젝트도 출처를 구분해 표시합니다. */
function projectOption(project: AnalyticsTargets['projects'][number]): TargetOption {
    const label = project.deleted
        ? `삭제된 프로젝트 · ${project.title}`
        : project.archived ? `${project.title} (보관)` : project.title;
    return { id: project.projectId, label };
}

/** 상세 링크에서 받은 ID를 옵션 조회 전이나 리소스 조회 실패 뒤에도 보여 줍니다. */
function TargetFilter({ label, value, options, pending, onChange }: {
    label: string;
    value?: number;
    options?: TargetOption[];
    pending: boolean;
    onChange: (value: number | undefined) => void;
}) {
    const selectedOptionMissing = value !== undefined && !options?.some(option => option.id === value);

    return (
        <label>
            <span>{label}</span>
            <select
                value={value ?? ''}
                disabled={pending}
                onChange={event => onChange(event.target.value ? Number(event.target.value) : undefined)}
            >
                <option value="">전체</option>
                {selectedOptionMissing && <option value={value}>{pending ? '선택한 대상' : '조회할 수 없는 대상'} ({value})</option>}
                {options?.map(option => <option key={option.id} value={option.id}>{option.label}</option>)}
            </select>
        </label>
    );
}

/** URL로 공유되는 분석 단위와 선택 필터를 한곳에서 편집합니다. */
function AnalyticsFilters({ query, targets, targetsLoading, update, reset }: {
    query: AnalyticsQuery;
    targets?: AnalyticsTargets;
    targetsLoading: boolean;
    update: (filters: Partial<AnalyticsQuery>) => void;
    reset: () => void;
}) {
    return (
        <FilterCard label="분석 필터" onReset={reset}>
            <label>
                <span>분석 단위</span>
                <select value={query.scopeType} onChange={event => update({
                    scopeType: event.target.value === 'PROJECT_GROUP' ? 'PROJECT_GROUP' : 'PROJECT'
                })}>
                    <option value="PROJECT">프로젝트</option>
                    <option value="PROJECT_GROUP">프로젝트 그룹</option>
                </select>
            </label>
            <label>
                <span>재무 시작일</span>
                <input type="date" value={query.startDate ?? ''} onChange={event => update({ startDate: event.target.value || undefined })} />
            </label>
            <label>
                <span>재무 종료일</span>
                <input type="date" value={query.endDate ?? ''} onChange={event => update({ endDate: event.target.value || undefined })} />
            </label>
            <TargetFilter label="담당 채널" value={query.channelId} pending={targetsLoading}
                options={targets?.channels.map(channel => ({ id: channel.channelId, label: channel.name }))}
                onChange={channelId => update({ channelId })} />
            <TargetFilter label="프로젝트 그룹" value={query.projectGroupId} pending={targetsLoading}
                options={targets?.projectGroups.map(group => ({ id: group.projectGroupId, label: group.name }))}
                onChange={projectGroupId => update({ projectGroupId })} />
            <TargetFilter label="프로젝트" value={query.projectId} pending={targetsLoading}
                options={targets?.projects.map(projectOption)} onChange={projectId => update({ projectId })} />
            <label>
                <span>프로젝트 상태</span>
                <select value={query.projectStatus ?? ''} onChange={event => update({
                    projectStatus: (event.target.value || undefined) as ProjectStatus | undefined
                })}>
                    <option value="">전체</option>
                    {Object.entries(PROJECT_STATUS_LABELS).map(([status, label]) => <option key={status} value={status}>{label}</option>)}
                </select>
            </label>
        </FilterCard>
    );
}

/** 제작팀과 로그인 사용자마다 분석 데이터의 수명을 분리합니다. */
export default function AnalyticsPage() {
    const { currentWorkspace } = useWorkspace();
    const { user } = useAuth();
    if (!currentWorkspace || !user) return null;
    return <AnalyticsWorkspace key={`${currentWorkspace.workspaceId}:${user.userId}`}
        workspaceId={currentWorkspace.workspaceId} userId={user.userId} />;
}

/** 현재 URL의 분석 결과와 필터 옵션을 독립적으로 조회하고 각 실패를 재시도합니다. */
function AnalyticsWorkspace({ workspaceId, userId }: { workspaceId: number; userId: number }) {
    const [params, setParams] = useSearchParams();
    const query = useMemo(() => readAnalyticsQuery(params), [params]);
    const invalidQuery = hasInvalidAnalyticsFilters(params, query);
    const fetchTargets = useCallback(() => listAnalyticsTargets(workspaceId, userId), [workspaceId, userId]);
    const fetchAnalytics = useCallback(() => getWorkspaceAnalytics(workspaceId, userId, query), [workspaceId, userId, query]);
    const targets = useAnalyticsLoad(fetchTargets, '분석 필터의 대상을 불러오지 못했습니다.');
    const analytics = useAnalyticsLoad(invalidQuery ? null : fetchAnalytics, '분석 결과를 불러오지 못했습니다.');
    const data = analytics.result?.data;
    const isEmpty = data && (data.scopeType === 'PROJECT' ? data.projects.length === 0 : data.projectGroups.length === 0);

    return (
        <div className="analytics-page project-area-page">
            <header className="analytics-page__header"><h1>재무 분석</h1></header>
            <AnalyticsFilters query={query} targets={targets.result?.data && {
                ...targets.result.data,
                projects: [...targets.result.data.projects, ...(data?.projects.filter(row => row.deleted) ?? [])]
            }} targetsLoading={!targets.result}
                update={filters => setParams(writeAnalyticsQuery({ ...query, ...filters }))}
                reset={() => setParams(new URLSearchParams())} />
            {targets.result?.error && (
                <div className="analytics-page__retry">
                    <FeedbackMessage type="error" message={targets.result.error} />
                    <button className="project-button" type="button" onClick={targets.retry}>필터 목록 다시 불러오기</button>
                </div>
            )}
            {invalidQuery ? (
                <FeedbackMessage type="error" message="주소의 분석 조건을 확인해 주세요. 필터를 초기화하거나 다시 선택할 수 있습니다." />
            ) : !analytics.result ? (
                <FeedbackMessage message="분석 결과를 불러오는 중입니다." />
            ) : analytics.result.error ? (
                <div className="analytics-page__retry">
                    <FeedbackMessage type="error" message={analytics.result.error} />
                    <button className="project-button" type="button" onClick={analytics.retry}>다시 불러오기</button>
                </div>
            ) : data && (
                isEmpty
                    ? <FeedbackMessage message="조건에 맞는 분석 대상이 없습니다." />
                    : <AnalyticsResults data={data} />
            )}
        </div>
    );
}
