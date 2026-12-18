import { useEffect, useState } from 'react';
import { useAuth } from '../contexts/AuthContext';
import { useWorkspace } from './useWorkspace';

/** 검색어가 URL에 노출되지 않도록 같은 사용자·제작팀의 현재 방문 이력에만 조회 조건을 저장한다. */
export function useListState<T>(name: string, initial: T) {
    const { user } = useAuth();
    const { currentWorkspace } = useWorkspace();
    const key = user?.userId + '/' + currentWorkspace?.workspaceId + '/' + name;
    const [value, setValue] = useState<T>(() => window.history.state?.ymsFilters?.[key] ?? initial);
    useEffect(() => {
        const state = window.history.state;
        window.history.replaceState({
            ...state, ymsFilters: { ...state?.ymsFilters, [key]: value }
        }, '');
    }, [key, value]);
    return [value, setValue] as const;
}
