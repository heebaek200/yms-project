import FeedbackMessage from '../components/common/FeedbackMessage';
import { watchAccess } from '../navigation/accessRefresh';
import {
    useCallback,
    useEffect,
    useMemo,
    useRef,
    useState,
    type ReactNode
} from 'react';

import { getWorkspaces } from '../api/rest/workspace';
import { membershipEvent } from '../api/rest/request';
import { useAuth } from './AuthContext';
import type { WorkspaceSummary } from '../types/workspace';
import {
    WORKSPACE_INVALIDATION_EVENT_KEY,
    notifyAccessLoss,
    clearCurrentWorkspaceSelection,
    loadWorkspaceSelectionCandidate,
    parseWorkspaceInvalidationEvent,
    removeInvalidWorkspaceSelection,
    saveWorkspaceSelection
} from '../workspace/workspaceSelectionStorage';
import { WorkspaceContext } from './workspaceContextStore';

type WorkspaceProviderProps = {
    children: ReactNode;
};

/**
 * 인증 사용자에게 참여 Workspace 목록과 탭별 현재 선택 상태를 제공합니다.
 * 서버 목록으로 저장값을 검증하고 다중 탭 권한 무효화 이벤트를 동기화합니다.
 * Route Guard가 초기 조회, 실패와 선택 없음 상태를 구분할 수 있게 상태를 노출합니다.
 */
function WorkspaceProvider({ children }: WorkspaceProviderProps) {
    const { user, isAuthenticated } = useAuth();
    const [workspaces, setWorkspaces] = useState<WorkspaceSummary[]>([]);
    const [selectionRevision, setSelectionRevision] = useState(0);
    const [currentWorkspaceId, setCurrentWorkspaceId] = useState<number | null>(null);
    const [isLoading, setIsLoading] = useState(false);
    const [backgroundError, setBackgroundError] = useState(false);
    const [errorMessage, setErrorMessage] = useState<string | null>(null);
    const [initializedUserId, setInitializedUserId] =
        useState<number | null>(null);
    const workspacesRef = useRef<WorkspaceSummary[]>([]);
    const latestRequestIdRef = useRef(0);
    const previousUserIdRef = useRef<number | null>(null);

    // 같은 세션의 토큰 교체로 업무 화면을 다시 마운트하지 않는다.
    const userId = isAuthenticated && user ? user.userId : null;
    const onboarding = !!(user?.policyConsentRequired || user?.profileSetupRequired);
    /**
     * 로그인 사용자의 Workspace 목록을 다시 조회하고 Context 상태를 갱신합니다.
     * 현재 탭 또는 사용자별 마지막 선택값이 목록에 있을 때만 현재 Workspace로 복원합니다.
     * 저장값이 무효하면 다른 탭에 권한 상실을 알리고 자동 대체 선택 없이 null을 유지합니다.
     * 생성과 초대 수락 화면에서도 호출할 수 있도록 최신 목록을 반환합니다.
     */
    const refreshWorkspaces = useCallback(async () => {
        if (userId === null || onboarding) {
            latestRequestIdRef.current += 1;
            workspacesRef.current = [];
            setWorkspaces([]);
            setCurrentWorkspaceId(null);
            setIsLoading(false);
            setBackgroundError(false);
            setErrorMessage(null);
            setInitializedUserId(null);
            return [];
        }

        const requestId = latestRequestIdRef.current + 1;
        latestRequestIdRef.current = requestId;

        try {
            setIsLoading(true);

            const response = await getWorkspaces();

            if (requestId !== latestRequestIdRef.current) {
                return response;
            }

            workspacesRef.current = response;
            setWorkspaces(response);

            // 탭별 선택값 또는 마지막 선택값을 서버 기준 참여 목록으로 다시 검증합니다.
            const storedWorkspaceId = loadWorkspaceSelectionCandidate(
                userId
            );
            const storedWorkspace = response.find(
                workspace => workspace.workspaceId === storedWorkspaceId
            );

            if (storedWorkspaceId !== null && !storedWorkspace) {
                notifyAccessLoss(
                    userId,
                    storedWorkspaceId
                );
            }

            const nextWorkspaceId = storedWorkspace?.workspaceId ?? null;
            setCurrentWorkspaceId(nextWorkspaceId);

            if (nextWorkspaceId !== null) {
                saveWorkspaceSelection(userId, nextWorkspaceId);
            }

            setBackgroundError(false);
            setErrorMessage(null);
            setInitializedUserId(userId);
            return response;
        } catch (error) {
            if (requestId !== latestRequestIdRef.current) {
                return [];
            }

            console.error(error);
            setErrorMessage('제작팀 목록을 불러오지 못했습니다.');
            setInitializedUserId(userId);
            return [];
        } finally {
            if (requestId === latestRequestIdRef.current) {
                setIsLoading(false);
            }
        }
    }, [userId, onboarding]);

    /**
     * 인증 사용자가 바뀌면 이전 계정의 현재 탭 선택을 제거하고 새 목록 검증을 시작합니다.
     * 사용자별 마지막 Workspace는 로그아웃 후에도 유지하여 다음 로그인 복원 후보로 사용합니다.
     * 초기화 완료 사용자 ID를 비워 Guard가 이전 계정 상태를 사용하지 않게 합니다.
     */
    useEffect(() => {
        const nextUserId = userId;
        const previousUserId = previousUserIdRef.current;

        if (previousUserId !== null && previousUserId !== nextUserId) {
            clearCurrentWorkspaceSelection(previousUserId);
        }

        if (previousUserId !== nextUserId) {
            workspacesRef.current = [];
            setWorkspaces([]);
            setCurrentWorkspaceId(null);
            setBackgroundError(false);
            setErrorMessage(null);
        }

        previousUserIdRef.current = nextUserId;
        setInitializedUserId(null);
        void refreshWorkspaces();
    }, [refreshWorkspaces, userId]);

    // 포커스 복귀와 권한 오류 시 현재 탭의 선택을 바꾸지 않고 멤버십만 대조한다.
    useEffect(() => {
        if (!user || user.profileSetupRequired || user.policyConsentRequired) return;
        let revision = latestRequestIdRef.current;
        const stop = watchAccess(() => {
            revision = latestRequestIdRef.current;
            return getWorkspaces();
        }, next => {
            if (revision !== latestRequestIdRef.current) return;
            const previous = workspacesRef.current;
            const merged = next.map(item => previous.find(old => old.workspaceId === item.workspaceId
                && old.myRole === item.myRole && old.name === item.name
                && old.activeProjectCount === item.activeProjectCount) ?? item);
            workspacesRef.current = merged;
            setWorkspaces(merged);
            for (const old of previous) {
                if (next.some(item => item.workspaceId === old.workspaceId)) continue;
                notifyAccessLoss(user.userId, old.workspaceId);
                setCurrentWorkspaceId(id => id === old.workspaceId ? null : id);
            }
        }, failed => {
            if (revision === latestRequestIdRef.current) setBackgroundError(failed);
        }, membershipEvent);
        const onStorage = (event: StorageEvent) => {
            if (event.key !== WORKSPACE_INVALIDATION_EVENT_KEY) return;
            const change = parseWorkspaceInvalidationEvent(event.newValue);
            if (change?.userId !== user.userId) return;
            removeInvalidWorkspaceSelection(user.userId, change.workspaceId);
            setCurrentWorkspaceId(id => id === change.workspaceId ? null : id);
            window.dispatchEvent(new Event(membershipEvent));
        };
        window.addEventListener('storage', onStorage);
        return () => {
            stop();
            window.removeEventListener('storage', onStorage);
        };
    }, [user]);

    // ID와 목록으로부터 화면에서 사용할 현재 Workspace 객체를 계산합니다.
    const currentWorkspace = useMemo(
        () => workspaces.find(
            workspace => workspace.workspaceId === currentWorkspaceId
        ) ?? null,
        [currentWorkspaceId, workspaces]
    );

    const isInitialized = user !== null
        && initializedUserId === user.userId;

    /**
     * 조회된 참여 목록에 존재하는 Workspace만 현재 탭의 작업 범위로 선택합니다.
     * 성공한 선택은 탭 세션과 사용자별 마지막 선택 저장소에 함께 기록합니다.
     * 다른 탭의 현재 선택에는 일반 Workspace 전환 이벤트를 보내지 않습니다.
     */
    const selectWorkspace = (workspaceId: number) => {
        if (!user || !workspacesRef.current.some(
            workspace => workspace.workspaceId === workspaceId
        )) {
            return false;
        }

        // 같은 제작팀을 다시 선택해도 이전 방의 응답과 구독을 이어받지 않는다.
        setSelectionRevision(value => value + 1);
        setCurrentWorkspaceId(workspaceId);
        saveWorkspaceSelection(user.userId, workspaceId);
        return true;
    };

    // Header와 Workspace 하위 화면이 동일한 현재 Workspace 상태를 공유합니다.
    return (
        <WorkspaceContext
            value={{
                workspaces,
                currentWorkspace,
                isLoading,
                isInitialized,
                errorMessage,
                selectionRevision,
                selectWorkspace,
                refreshWorkspaces
            }}
        >
            {children}
            {backgroundError && <FeedbackMessage type="error" message="제작팀 접근 권한을 확인하지 못했습니다."
                onRetry={() => window.dispatchEvent(new Event(membershipEvent))} />}
        </WorkspaceContext>
    );
}

export default WorkspaceProvider;
