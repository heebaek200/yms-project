import type { AnalyticsQuery } from '../api/analytics/analytics';
import { PROJECT_STATUS_LABELS } from '../projectStatuses';
import type { ProjectStatus } from '../types/projectGroup';

const TARGET_KEYS = ['channelId', 'projectGroupId', 'projectId'] as const;
const PORTABLE_KEYS = ['scopeType', 'startDate', 'endDate', 'projectStatus'] as const;
const QUERY_KEYS = ['scopeType', 'startDate', 'endDate', ...TARGET_KEYS, 'projectStatus'] as const;

/** URL의 대상 ID는 양의 정수 형태만 허용합니다. */
function readId(value: string | null) {
    if (!value || !/^\d+$/.test(value)) return undefined;
    const id = Number(value);
    return Number.isSafeInteger(id) && id > 0 ? id : undefined;
}

/** URL에서 AND 조회 조건을 복원합니다. 날짜 범위의 유효성은 분석 API가 판정합니다. */
export function readAnalyticsQuery(params: URLSearchParams): AnalyticsQuery {
    const status = params.get('projectStatus');
    return {
        scopeType: params.get('scopeType') === 'PROJECT_GROUP' ? 'PROJECT_GROUP' : 'PROJECT',
        startDate: params.get('startDate') || undefined,
        endDate: params.get('endDate') || undefined,
        channelId: readId(params.get('channelId')),
        projectGroupId: readId(params.get('projectGroupId')),
        projectId: readId(params.get('projectId')),
        projectStatus: status && Object.hasOwn(PROJECT_STATUS_LABELS, status) ? status as ProjectStatus : undefined
    };
}

/** 잘못된 링크가 멀쩡한 전체 조건으로 조용히 확대되어 집계되는 것을 막습니다. */
export function hasInvalidAnalyticsFilters(params: URLSearchParams, query: AnalyticsQuery) {
    const scope = params.get('scopeType');
    return (scope !== null && scope !== query.scopeType)
        || TARGET_KEYS.some(key => params.has(key) && query[key] === undefined)
        || (params.has('projectStatus') && query.projectStatus === undefined)
        || QUERY_KEYS.some(key => params.getAll(key).length > 1);
}

/** 화면 필터와 상세 바로가기에 동일한 파라미터 이름과 직렬화 순서를 사용합니다. */
export function writeAnalyticsQuery(query: AnalyticsQuery) {
    const params = new URLSearchParams();
    for (const key of QUERY_KEYS) {
        const value = query[key];
        if (value !== undefined) params.set(key, String(value));
    }
    return params;
}

/** 분석 단위와 대상이 포함된 직접 진입 주소를 만듭니다. */
export function analyticsPath(query: AnalyticsQuery) {
    return `/analytics?${writeAnalyticsQuery(query)}`;
}

/** 제작팀에 종속된 식별자를 버리고 공통 조회 조건만 새 제작팀에 전달합니다. */
export function readAnalyticsWorkspaceSwitchQuery(params: URLSearchParams) {
    const result = new URLSearchParams();
    params.forEach((value, key) => {
        if (PORTABLE_KEYS.some(portable => portable === key)) result.append(key, value);
    });
    return result;
}
