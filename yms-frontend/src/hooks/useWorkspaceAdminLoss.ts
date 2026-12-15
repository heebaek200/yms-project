import { useLayoutEffect, useRef } from 'react';
import { useWorkspace } from './useWorkspace';

/** 같은 제작팀에서 관리 권한을 잃으면 화면이 그려지기 전에 권한이 사라진 데이터만 정리합니다. */
export function useWorkspaceAdminLoss(onLoss: () => void) {
    const { currentWorkspace } = useWorkspace();
    const previous = useRef(currentWorkspace);

    useLayoutEffect(() => {
        const before = previous.current;
        previous.current = currentWorkspace;
        if (before && before.workspaceId === currentWorkspace?.workspaceId
            && before.myRole !== 'MEMBER' && currentWorkspace.myRole === 'MEMBER') {
            onLoss();
        }
    }, [currentWorkspace, onLoss]);
}
