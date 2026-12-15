type ProjectListState = {
    listSearch: string;
    listPosition?: { userId: number; workspaceId: number; top: number };
};

/** 현재 권한으로 선택할 수 없는 그룹과 그 페이지를 지웁니다. URL 교체가 불필요하면 null을 반환합니다. */
export function projectListGroupCorrection(params: URLSearchParams, groups: { projectGroupId: number }[]): string | null {
    const selected = params.get('projectGroupId');
    if (selected === null || groups.some(group => String(group.projectGroupId) === selected)) return null;

    const next = new URLSearchParams(params);
    next.delete('projectGroupId');
    next.delete('page');
    return next.toString();
}

/** 권한 변경·삭제·보관으로 현재 페이지가 사라지면 같은 조건의 마지막 페이지로 보정합니다. */
export function projectListPageCorrection(params: URLSearchParams, totalPages: number): string | null {
    const lastPage = Math.max(1, totalPages);
    if ((Number(params.get('page')) || 1) <= lastPage) return null;

    const next = new URLSearchParams(params);
    if (lastPage === 1) next.delete('page'); else next.set('page', String(lastPage));
    return next.toString();
}

/** 뒤로가기용 목록 이력과 상세 화면의 목록 링크에 같은 진입 위치를 남깁니다. */
export function rememberProjectListPosition(userId: number, workspaceId: number, params: URLSearchParams): ProjectListState {
    const state = {
        listSearch: params.toString(),
        listPosition: { userId, workspaceId, top: window.scrollY }
    };
    // Router의 key·idx와 공통 헤더가 기록한 제작팀 소속은 유지합니다.
    const current = window.history.state;
    window.history.replaceState({ ...current, usr: { ...current?.usr, ...state } }, '');
    return state;
}

/** 상세 탭 사이에서는 알림 포커스 요청을 제외한 목록 복귀 정보만 전달합니다. */
export function readProjectListState(state: unknown): ProjectListState | undefined {
    const source = state as ProjectListState | null;
    if (typeof source?.listSearch !== 'string') return undefined;
    return { listSearch: source.listSearch, listPosition: source.listPosition };
}

/** 목록에서 시작하지 않은 상세 화면은 기본 프로젝트 목록으로 복귀합니다. */
export function projectListDestination(source: unknown) {
    const state = readProjectListState(source);
    return { to: state?.listSearch ? `/projects?${state.listSearch}` : '/projects', state };
}

/** 같은 사용자·제작팀의 같은 필터와 페이지에서만 저장된 위치를 사용합니다. */
export function projectListScrollTop(source: unknown, userId: number, workspaceId: number, params: URLSearchParams) {
    const state = readProjectListState(source);
    const position = state?.listPosition;
    if (!position || position.userId !== userId || position.workspaceId !== workspaceId
        || state.listSearch !== params.toString() || !Number.isFinite(position.top)) return undefined;
    return position.top;
}
