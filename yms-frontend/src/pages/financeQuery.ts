import { FINANCE_SCOPE_LABELS, FINANCE_TARGET_KEYS, type FinanceQuery, type FinanceScope } from '../api/finance/financialEntries';

const TARGET_SCOPES = Object.keys(FINANCE_TARGET_KEYS) as (keyof typeof FINANCE_TARGET_KEYS)[];

/** URL의 양의 정수만 대상 ID나 페이지로 사용합니다. */
function readPositiveInteger(params: URLSearchParams, key: string): number | undefined {
    const value = Number(params.get(key));
    return Number.isSafeInteger(value) && value > 0 ? value : undefined;
}

/** 명시된 귀속 단위에 해당하는 ID 하나만 조회와 폼 초기값에 전달합니다. */
export function readFinanceQuery(params: URLSearchParams, typeParam: string): FinanceQuery {
    const scopeParam = params.get('scopeType');
    let scopeType: FinanceScope | undefined;
    if (scopeParam === null) {
        const matchingScopes = TARGET_SCOPES.filter(scope => readPositiveInteger(params, FINANCE_TARGET_KEYS[scope]) !== undefined);
        if (matchingScopes.length === 1) scopeType = matchingScopes[0];
    } else if (Object.hasOwn(FINANCE_SCOPE_LABELS, scopeParam)) {
        scopeType = scopeParam as FinanceScope;
    }
    const targetKey = scopeType && scopeType !== 'WORKSPACE' ? FINANCE_TARGET_KEYS[scopeType] : undefined;
    const status = params.get('status');

    return {
        scopeType,
        ...(targetKey ? { [targetKey]: readPositiveInteger(params, targetKey) } : {}),
        entryType: params.get(typeParam) || undefined,
        startDate: params.get('startDate') || undefined,
        endDate: params.get('endDate') || undefined,
        status: status === 'VOIDED' || status === 'ALL' ? status : 'ACTIVE',
        page: readPositiveInteger(params, 'page') ?? 1
    };
}

/** 조회 조건과 저장 항목에서 귀속 단위에 해당하는 대상 ID를 읽습니다. */
export function financeTargetId(target: FinanceQuery): number | null {
    const { scopeType } = target;
    return scopeType && scopeType !== 'WORKSPACE' ? target[FINANCE_TARGET_KEYS[scopeType]] ?? null : null;
}
