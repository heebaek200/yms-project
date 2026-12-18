import { useCallback, useEffect, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router';

import {
    createWorkspace,
    type CreateWorkspaceRequest
} from '../api/workspaces/workspaces';
import {
    acceptWorkspaceInvitation,
    getPendingWorkspaceInvitations,
    rejectWorkspaceInvitation
} from '../api/workspaces/invitations';
import {
    getWorkspaceMemberDepartureImpact,
    getWorkspaceMembers,
    leaveWorkspace
} from '../api/workspaces/members';
import Brand from '../components/common/Brand';
import FeedbackMessage, {
    type FeedbackMessageType
} from '../components/common/FeedbackMessage';
import WorkspaceCard from '../components/workspace/WorkspaceCard';
import WorkspaceDepartureBlocker, {
    type ProjectDestination
} from '../components/workspace/WorkspaceDepartureBlocker';
import WorkspaceDepartureModal from '../components/workspace/WorkspaceDepartureModal';
import WorkspaceCreateForm from '../components/workspace/WorkspaceCreateForm';
import WorkspaceInvitationList from '../components/workspace/WorkspaceInvitationList';
import ModalDialog from '../components/common/ModalDialog';
import { useAuth } from '../contexts/AuthContext';
import { useWorkspace } from '../hooks/useWorkspace';
import type {
    WorkspaceInvitation,
    WorkspaceSummary
} from '../types/workspace';
import type {
    WorkspaceDepartureImpact,
    WorkspaceOwnedProjectImpact
} from '../types/workspaceSettings';
import { broadcastWorkspaceInvalidation } from '../workspace/workspaceSelectionStorage';

import './WorkspaceOnboardingPage.css';

type PageFeedback = {
    type: FeedbackMessageType;
    message: string;
};

type CreateFieldErrors = {
    name: string;
    description: string;
};

const EMPTY_CREATE_FIELD_ERRORS: CreateFieldErrors = {
    name: '',
    description: ''
};

/** URL의 초대 ID를 양의 정수로만 해석합니다. */
function readPositiveId(value: string | null): number | null {
    if (!value || !/^\d+$/.test(value)) return null;
    const id = Number(value);
    return Number.isSafeInteger(id) && id > 0 ? id : null;
}

/**
 * SCR-03에서 참여 Workspace 선택, 새 Workspace 생성과 수신 초대 처리를 제공합니다.
 * WorkspaceContext 목록과 선택 상태를 갱신하고 명시적 입장 또는 생성 후 Dashboard로 이동합니다.
 * 전역 인증·프로필·Workspace Route Guard는 후속 #30의 책임으로 남겨 둡니다.
 */
function WorkspaceOnboardingPage() {
    const navigate = useNavigate();
    const [searchParams, setSearchParams] = useSearchParams();
    const { user, signOut } = useAuth();
    const {
        workspaces,
        currentWorkspace,
        isLoading: isWorkspaceLoading,
        errorMessage: workspaceErrorMessage,
        selectWorkspace,
        refreshWorkspaces
    } = useWorkspace();

    const [invitations, setInvitations] = useState<WorkspaceInvitation[]>([]);
    const [isInvitationLoading, setIsInvitationLoading] = useState(true);
    const [invitationLoadError, setInvitationLoadError] = useState('');
    const [processingInvitationIds, setProcessingInvitationIds] =
        useState<Set<number>>(() => new Set());
    const [enteringWorkspaceId, setEnteringWorkspaceId] =
        useState<number | null>(null);
    const [isCreateFormOpen, setIsCreateFormOpen] = useState(false);
    const [workspaceName, setWorkspaceName] = useState('');
    const [workspaceDescription, setWorkspaceDescription] = useState('');
    const [createFieldErrors, setCreateFieldErrors] =
        useState<CreateFieldErrors>(EMPTY_CREATE_FIELD_ERRORS);
    const [isCreating, setIsCreating] = useState(false);
    const [createError, setCreateError] = useState('');
    const [feedback, setFeedback] = useState<PageFeedback | null>(null);
    const [departureWorkspace, setDepartureWorkspace] =
        useState<WorkspaceSummary | null>(null);
    const [departureImpact, setDepartureImpact] =
        useState<WorkspaceDepartureImpact | null>(null);
    const [departureActorUserId, setDepartureActorUserId] =
        useState<number | null>(null);
    const [isDepartureLoading, setIsDepartureLoading] = useState(false);
    const [leaveConfirmation, setLeaveConfirmation] = useState('');
    const [departureError, setDepartureError] = useState('');
    const [isLeaving, setIsLeaving] = useState(false);
    const [isOpeningDepartureProject, setIsOpeningDepartureProject] =
        useState(false);
    const invitationQuery = searchParams.get('invitationId');
    const invitationTargetId = readPositiveId(invitationQuery);

    /** 처리되었거나 유효하지 않은 초대 목적지만 현재 이력 항목에서 제거합니다. */
    const clearInvitationTarget = useCallback((message?: string) => {
        if (message) {
            setFeedback(current => current ?? { type: 'warning', message });
        }
        if (!searchParams.has('invitationId')) return;
        const next = new URLSearchParams(searchParams);
        next.delete('invitationId');
        setSearchParams(next, { replace: true });
    }, [searchParams, setSearchParams]);

    /**
     * 현재 사용자에게 도착한 유효한 PENDING 초대를 다시 조회합니다.
     * Workspace 목록 오류와 독립적으로 처리해 한 영역의 실패가 다른 영역을 가리지 않게 합니다.
     * 조회 실패 시 기존 목록을 비우고 해당 영역에 재시도 가능한 오류를 표시합니다.
     */
    const loadInvitations = useCallback(async () => {
        if (!user) {
            setInvitations([]);
            setIsInvitationLoading(false);
            return;
        }

        try {
            setIsInvitationLoading(true);
            setInvitationLoadError('');

            const response = await getPendingWorkspaceInvitations(user.email);
            setInvitations(response.data);
        } catch (error) {
            console.error(error);
            setInvitations([]);
            setInvitationLoadError('대기 중인 초대를 불러오지 못했습니다.');
        } finally {
            setIsInvitationLoading(false);
        }
    }, [user]);

    /** 유효한 알림 목적지 카드를 화면에 맞추고 키보드 포커스를 전달합니다. */
    useEffect(() => {
        if (invitationQuery === null) return;
        if (invitationTargetId === null) {
            clearInvitationTarget('요청한 초대를 확인할 수 없습니다.');
            return;
        }
        if (isInvitationLoading || invitationLoadError) return;
        if (!invitations.some(invitation => invitation.invitationId === invitationTargetId)) {
            clearInvitationTarget('요청한 초대를 확인할 수 없습니다.');
            return;
        }

        const frame = window.requestAnimationFrame(() => {
            if (document.querySelector('[aria-modal="true"]')) return;
            const target = document.getElementById(
                `workspace-invitation-${invitationTargetId}`
            );
            target?.focus({ preventScroll: true });
            target?.scrollIntoView({ behavior: 'smooth', block: 'center' });
        });
        return () => window.cancelAnimationFrame(frame);
    }, [
        clearInvitationTarget,
        invitationLoadError,
        invitationQuery,
        invitationTargetId,
        invitations,
        isInvitationLoading
    ]);

    useEffect(() => {
        void loadInvitations();
    }, [loadInvitations]);

    /**
     * 선택한 Workspace를 전역 현재 Workspace로 저장하고 Dashboard로 이동합니다.
     * 카드별 진행 상태를 표시해 빠른 중복 클릭으로 다른 Workspace가 선택되지 않게 합니다.
     * 실제 접근 차단과 직접 URL 검증은 후속 #30 Route Guard에서 수행합니다.
     */
    const handleWorkspaceEnter = (workspaceId: number) => {
        if (enteringWorkspaceId !== null) {
            return;
        }

        setEnteringWorkspaceId(workspaceId);
        selectWorkspace(workspaceId);
        navigate('/dashboard');
    };

    /** 제작팀 카드에서 자기 멤버십과 이탈 영향을 조회한 뒤 차단 또는 확인 모달을 엽니다. */
    const openDepartureModal = async (workspace: WorkspaceSummary) => {
        if (!user || isDepartureLoading) return;

        setDepartureWorkspace(workspace);
        setDepartureImpact(null);
        setDepartureActorUserId(null);
        setLeaveConfirmation('');
        setDepartureError('');
        setIsDepartureLoading(true);

        try {
            const memberResponse = await getWorkspaceMembers(workspace.workspaceId, {
                status: 'ACTIVE'
            });
            const self = memberResponse.data.find(member => (
                member.email.toLocaleLowerCase() === user.email.toLocaleLowerCase()
            ));
            if (!self) throw new Error('ACTIVE workspace member not found');
            setDepartureActorUserId(self.userId);

            const impactResponse = await getWorkspaceMemberDepartureImpact(
                workspace.workspaceId,
                self.workspaceMemberId,
                self.userId
            );
            if (!impactResponse.success) {
                setDepartureError(impactResponse.message);
                return;
            }
            setDepartureImpact(impactResponse.data);
        } catch (error) {
            console.error(error);
            setDepartureError('제작팀 나가기 영향을 확인하지 못했습니다.');
        } finally {
            setIsDepartureLoading(false);
        }
    };

    /** 모달의 임시 입력과 조회 결과를 모두 비우고 제작팀 목록으로 돌아갑니다. */
    const closeDepartureModal = () => {
        if (isLeaving || isOpeningDepartureProject) return;
        setDepartureWorkspace(null);
        setDepartureImpact(null);
        setDepartureActorUserId(null);
        setLeaveConfirmation('');
        setDepartureError('');
    };

    /** 차단 Project가 다른 제작팀이면 현재 탭만 전환한 뒤 확정된 해결 화면으로 이동합니다. */
    const openDepartureProject = async (
        project: WorkspaceOwnedProjectImpact,
        destination: ProjectDestination
    ) => {
        if (!departureWorkspace) return;

        try {
            setIsOpeningDepartureProject(true);
            setDepartureError('');
            const latestWorkspaces = await refreshWorkspaces();
            const canAccessTarget = latestWorkspaces.some(workspace => (
                workspace.workspaceId === departureWorkspace.workspaceId
            ));

            if (!canAccessTarget
                || !selectWorkspace(departureWorkspace.workspaceId)) {
                setDepartureError(
                    `${departureWorkspace.name} 제작팀에 더 이상 접근할 수 없습니다.`
                );
                return;
            }

            // 최신 접근 권한과 현재 탭의 선택 갱신이 모두 성공한 뒤에만 Project Route로 이동합니다.
            setDepartureWorkspace(null);
            setDepartureImpact(null);
            setDepartureActorUserId(null);
            setLeaveConfirmation('');
            navigate(destination === 'MEMBERS'
                ? `/projects/${project.projectId}/members`
                : `/projects/${project.projectId}`
            );
        } catch (error) {
            console.error(error);
            setDepartureError('제작팀 접근 권한을 확인하지 못했습니다.');
        } finally {
            setIsOpeningDepartureProject(false);
        }
    };

    /** 제작팀 이름 확인 후 나가기를 요청하고 모든 탭에 권한 무효화를 전파합니다. */
    const handleWorkspaceLeave = async () => {
        if (!user || !departureWorkspace || !departureImpact
            || departureActorUserId === null) return;
        if (leaveConfirmation !== departureWorkspace.name) return;

        try {
            setIsLeaving(true);
            setDepartureError('');
            const response = await leaveWorkspace(
                departureWorkspace.workspaceId,
                departureActorUserId
            );

            if (!response.success) {
                // 사전 조회 이후 경쟁 변경이 생기면 최신 영향을 다시 열어 해결 경로를 제공합니다.
                if (response.errorCode === 'LAST_OWNER_REQUIRED'
                    || response.errorCode === 'PROJECT_MEMBER_STATE_CHANGED'
                    || response.errorCode === 'PROJECT_OWNERSHIP_TRANSFER_REQUIRED') {
                    const impactResponse = await getWorkspaceMemberDepartureImpact(
                        departureWorkspace.workspaceId,
                        departureImpact.workspaceMemberId,
                        departureActorUserId
                    );
                    if (impactResponse.success) setDepartureImpact(impactResponse.data);
                }
                setDepartureError(response.message);
                return;
            }

            broadcastWorkspaceInvalidation(
                user.userId,
                departureWorkspace.workspaceId
            );
            // 목록이 다시 그려진 후 모달을 닫아 다음 제작팀의 첫 동작을 찾을 수 있게 합니다.
            await refreshWorkspaces();
            setDepartureWorkspace(null);
            setDepartureImpact(null);
            setDepartureActorUserId(null);
            setLeaveConfirmation('');
            setFeedback({
                type: 'success',
                message: response.message ?? '제작팀에서 나왔습니다.'
            });
        } catch (error) {
            console.error(error);
            setDepartureError('제작팀에서 나가지 못했습니다.');
        } finally {
            setIsLeaving(false);
        }
    };

    /** 취소 시 메뉴로, 탈퇴 시 기존 순서의 다음 제작팀 또는 목록 제목으로 복귀합니다. */
    const departureIndex = workspaces.findIndex(item => item.workspaceId === departureWorkspace?.workspaceId);
    const nextWorkspace = departureIndex < 0 ? undefined : workspaces[departureIndex + 1];
    const departureFocus = () => (
        document.querySelector<HTMLElement>(`#workspace-card-${departureWorkspace?.workspaceId} summary`)
        ?? document.querySelector<HTMLElement>(`#workspace-card-${nextWorkspace?.workspaceId} summary`)
        ?? document.getElementById('workspace-list-title')
    );

    /** 입력 내용은 다시 열 때까지 유지하고 이전 제출의 오류는 닫을 때 제거합니다. */
    const closeCreateModal = () => {
        if (isCreating) return;
        setIsCreateFormOpen(false);
        setCreateFieldErrors(EMPTY_CREATE_FIELD_ERRORS);
        setCreateError('');
    };

    /**
     * 새 Workspace 생성 요청을 검증하고 성공 결과를 Context 목록과 현재 선택값에 반영합니다.
     * 서버 필드 오류는 이름과 설명 입력에 각각 연결하고 일반 오류도 모달에 표시합니다.
     * 생성된 사용자는 OWNER이며 생성 직후 해당 Workspace의 Dashboard로 이동합니다.
     */
    const handleWorkspaceCreate = async (
        event: React.SubmitEvent<HTMLFormElement>
    ) => {
        event.preventDefault();

        if (!user || isCreating) {
            return;
        }

        const request: CreateWorkspaceRequest = {
            name: workspaceName,
            description: workspaceDescription
        };

        try {
            setIsCreating(true);
            setFeedback(null);
            setCreateError('');
            setCreateFieldErrors(EMPTY_CREATE_FIELD_ERRORS);

            const response = await createWorkspace(request, user);

            if (!response.success) {
                const nextErrors = { ...EMPTY_CREATE_FIELD_ERRORS };

                response.errors?.forEach(error => {
                    if (error.field === 'name') {
                        nextErrors.name = error.reason;
                    }
                    if (error.field === 'description') {
                        nextErrors.description = error.reason;
                    }
                });

                setCreateFieldErrors(nextErrors);
                if (!nextErrors.name && !nextErrors.description) {
                    setCreateError(response.message);
                } else {
                    const field = nextErrors.name ? 'workspace-name' : 'workspace-description';
                    window.requestAnimationFrame(() => document.getElementById(field)?.focus());
                }
                return;
            }

            await refreshWorkspaces();
            if (!selectWorkspace(response.data.workspaceId)) {
                // 생성 결과는 이미 저장됐으므로 조회 실패를 생성 실패로 안내해 중복 제출을 유도하지 않습니다.
                setIsCreateFormOpen(false);
                setWorkspaceName('');
                setWorkspaceDescription('');
                setFeedback({ type: 'warning', message: '제작팀이 생성됐습니다. 목록을 다시 불러온 뒤 입장해 주세요.' });
                return;
            }
            navigate('/dashboard');
        } catch (error) {
            console.error(error);
            setCreateError('제작팀을 만들지 못했습니다. 잠시 후 다시 시도해 주세요.');
        } finally {
            setIsCreating(false);
        }
    };

    /**
     * 초대 처리 중인 ID를 Set에 추가하거나 제거해 해당 행의 버튼만 비활성화합니다.
     * 함수형 상태 갱신을 사용하여 동시에 처리되는 다른 초대 ID를 잃지 않습니다.
     * 수락과 거절 동작이 동일한 중복 제출 방지 정책을 공유합니다.
     */
    const setInvitationProcessing = (
        invitationId: number,
        isProcessing: boolean
    ) => {
        setProcessingInvitationIds(currentIds => {
            const nextIds = new Set(currentIds);

            if (isProcessing) {
                nextIds.add(invitationId);
            } else {
                nextIds.delete(invitationId);
            }

            return nextIds;
        });
    };

    /**
     * PENDING 초대를 수락하고 새 Workspace 멤버십을 Context 목록에 즉시 반영합니다.
     * 만료·취소 등 상태 경합 오류는 사용자에게 알린 뒤 서버 기준 목록을 다시 조회합니다.
     * 수락만으로 자동 입장하지 않고 사용자가 새 카드에서 명시적으로 선택하도록 유지합니다.
     */
    const handleInvitationAccept = async (invitationId: number) => {
        if (!user || processingInvitationIds.has(invitationId)) {
            return;
        }

        try {
            setInvitationProcessing(invitationId, true);
            setFeedback(null);

            const response = await acceptWorkspaceInvitation(invitationId, user);

            if (!response.success) {
                setFeedback({ type: 'error', message: response.message });
                await loadInvitations();
                return;
            }

            if (invitationTargetId === invitationId) clearInvitationTarget();
            setInvitations(currentInvitations => currentInvitations.filter(
                invitation => invitation.invitationId !== invitationId
            ));
            await refreshWorkspaces();
            setFeedback({ type: 'success', message: response.message ?? '초대를 수락했습니다.' });
        } catch (error) {
            console.error(error);
            setFeedback({
                type: 'error',
                message: '초대를 수락하지 못했습니다. 잠시 후 다시 시도해 주세요.'
            });
        } finally {
            setInvitationProcessing(invitationId, false);
        }
    };

    /**
     * PENDING 초대를 거절하고 성공한 항목을 대기 목록에서 제거합니다.
     * 만료·취소 등 상태 경합 오류는 사용자에게 알린 뒤 최신 초대 목록을 다시 조회합니다.
     * 처리 중에는 해당 초대의 수락과 거절 버튼만 비활성화합니다.
     */
    const handleInvitationReject = async (invitationId: number) => {
        if (!user || processingInvitationIds.has(invitationId)) {
            return;
        }

        try {
            setInvitationProcessing(invitationId, true);
            setFeedback(null);

            const response = await rejectWorkspaceInvitation(
                invitationId,
                user.email
            );

            if (!response.success) {
                setFeedback({ type: 'error', message: response.message });
                await loadInvitations();
                return;
            }

            if (invitationTargetId === invitationId) clearInvitationTarget();
            setInvitations(currentInvitations => currentInvitations.filter(
                invitation => invitation.invitationId !== invitationId
            ));
            setFeedback({ type: 'success', message: response.message ?? '초대를 거절했습니다.' });
        } catch (error) {
            console.error(error);
            setFeedback({
                type: 'error',
                message: '초대를 거절하지 못했습니다. 잠시 후 다시 시도해 주세요.'
            });
        } finally {
            setInvitationProcessing(invitationId, false);
        }
    };

    return (
        <main className="workspace-onboarding-page">
            <section className="workspace-onboarding-panel">
                <header className="workspace-onboarding-header">
                    <Brand />
                    <div>
                        <p className="workspace-onboarding-header__eyebrow">
                            제작팀 선택
                        </p>
                        <h1>함께 작업할 제작팀을 선택하세요</h1>
                        <p>
                            참여 중인 제작팀에 입장하거나 새 제작팀을 만들 수 있습니다.
                        </p>
                    </div>
                    <nav className="workspace-onboarding-header__actions" aria-label="정책 및 계정">
                        <a href="/profile-setup">프로필 설정</a>
                        <a href="/terms" target="_blank" rel="noopener">이용약관</a>
                        <a href="/privacy" target="_blank" rel="noopener">개인정보 처리방침</a>
                        <button type="button" className="onboarding-logout" onClick={signOut}>로그아웃</button>
                    </nav>
                </header>

                {feedback && (
                    <FeedbackMessage
                        type={feedback.type}
                        message={feedback.message}
                    />
                )}

                <section
                    className="workspace-onboarding-section"
                    aria-labelledby="workspace-list-title"
                >
                    <div className="workspace-onboarding-section__header">
                        <div>
                            <h2 id="workspace-list-title" data-modal-list tabIndex={-1}>내 제작팀</h2>
                            <p>현재 참여 중인 제작팀 목록입니다.</p>
                        </div>
                        <button
                            type="button"
                            className="workspace-primary-button"
                            id="workspace-create-trigger"
                            aria-haspopup="dialog"
                            onClick={() => {
                                setIsCreateFormOpen(true);
                                setFeedback(null);
                            }}
                        >
                            + 새 제작팀
                        </button>
                    </div>

                    {isWorkspaceLoading ? (
                        <p className="workspace-state-message">
                            제작팀 목록을 불러오는 중...
                        </p>
                    ) : workspaceErrorMessage ? (
                        <div className="workspace-retry-state">
                            <FeedbackMessage
                                type="error"
                                message={workspaceErrorMessage}
                            />
                            <button
                                type="button"
                                className="workspace-secondary-button"
                                onClick={() => void refreshWorkspaces()}
                            >
                                다시 시도
                            </button>
                        </div>
                    ) : workspaces.length === 0 ? (
                        <div className="workspace-empty-state">
                            <strong>아직 참여 중인 제작팀이 없습니다.</strong>
                            <p>새 제작팀을 만들거나 도착한 초대를 확인해 주세요.</p>
                        </div>
                    ) : (
                        <div className="workspace-card-grid">
                            {workspaces.map(workspace => (
                                <WorkspaceCard
                                    key={workspace.workspaceId}
                                    workspace={workspace}
                                    isCurrent={
                                        currentWorkspace?.workspaceId
                                        === workspace.workspaceId
                                    }
                                    isEntering={
                                        enteringWorkspaceId === workspace.workspaceId
                                    }
                                    onEnter={handleWorkspaceEnter}
                                    onLeave={workspace => {
                                        void openDepartureModal(workspace);
                                    }}
                                />
                            ))}
                        </div>
                    )}
                </section>

                <section
                    className="workspace-onboarding-section"
                    aria-labelledby="workspace-invitation-title"
                >
                    <div className="workspace-onboarding-section__header">
                        <div>
                            <h2 id="workspace-invitation-title">대기 중 초대</h2>
                            <p>내 이메일로 도착한 제작팀 초대입니다.</p>
                        </div>
                    </div>

                    {isInvitationLoading ? (
                        <p className="workspace-state-message">
                            초대 목록을 불러오는 중...
                        </p>
                    ) : invitationLoadError ? (
                        <div className="workspace-retry-state">
                            <FeedbackMessage
                                type="error"
                                message={invitationLoadError}
                            />
                            <button
                                type="button"
                                className="workspace-secondary-button"
                                onClick={() => void loadInvitations()}
                            >
                                다시 시도
                            </button>
                        </div>
                    ) : (
                        <WorkspaceInvitationList
                            invitations={invitations}
                            processingInvitationIds={processingInvitationIds}
                            onAccept={invitationId => {
                                void handleInvitationAccept(invitationId);
                            }}
                            onReject={invitationId => {
                                void handleInvitationReject(invitationId);
                            }}
                        />
                    )}
                </section>
            </section>

            {isCreateFormOpen && (
                <ModalDialog
                    titleId="workspace-create-title"
                    focusFallback={() => document.getElementById('workspace-create-trigger')}
                    title="새 제작팀 만들기"
                    description="생성한 사용자는 제작팀 소유자가 됩니다."
                    closeDisabled={isCreating}
                    onRequestClose={closeCreateModal}
                >
                    <WorkspaceCreateForm
                        name={workspaceName}
                        description={workspaceDescription}
                        nameError={createFieldErrors.name}
                        descriptionError={createFieldErrors.description}
                        errorMessage={createError}
                        isSubmitting={isCreating}
                        onNameChange={setWorkspaceName}
                        onDescriptionChange={setWorkspaceDescription}
                        onCancel={closeCreateModal}
                        onSubmit={handleWorkspaceCreate}
                    />
                </ModalDialog>
            )}

            {departureWorkspace && departureImpact
                && (departureImpact.isLastActiveOwner
                    || departureImpact.ownedProjects.length > 0) && (
                <WorkspaceDepartureBlocker
                    focusFallback={departureFocus}
                    workspaceName={departureWorkspace.name}
                    targetName={user?.name ?? '현재 사용자'}
                    impact={departureImpact}
                    switchesWorkspace={
                        currentWorkspace?.workspaceId !== departureWorkspace.workspaceId
                    }
                    onOpenProject={openDepartureProject}
                    errorMessage={departureError}
                    isNavigating={isOpeningDepartureProject}
                    onClose={closeDepartureModal}
                />
            )}

            {departureWorkspace && (!departureImpact || (
                !departureImpact.isLastActiveOwner
                && departureImpact.ownedProjects.length === 0
            )) && (
                <WorkspaceDepartureModal
                    closeDisabled={isLeaving}
                    focusFallback={departureFocus}
                    titleId="workspace-leave-title"
                    title={`${departureWorkspace.name}에서 나갈까요?`}
                    description="제작팀 접근과 현재 프로젝트 참여가 종료되며 과거 작업 이력은 유지됩니다."
                    onRequestClose={closeDepartureModal}
                >
                    <div className="workspace-departure-modal__body">
                        {isDepartureLoading ? (
                            <p role="status">나가기 영향을 확인하고 있습니다...</p>
                        ) : departureError && !departureImpact ? (
                            <FeedbackMessage type="error" message={departureError} />
                        ) : departureImpact && (
                            <>
                                {departureError && (
                                    <FeedbackMessage type="error" message={departureError} />
                                )}
                                <div className="workspace-departure-modal__notice">
                                    <strong>현재 참여 프로젝트 {departureImpact.activeProjectParticipationCount}개</strong>
                                    <p>미완료 담당 작업 {departureImpact.incompleteAssignedTaskCount}개가 재지정 필요 상태가 됩니다.</p>
                                </div>
                                <label className="workspace-departure-modal__field">
                                    확인을 위해 <strong>{departureWorkspace.name}</strong>을 입력해 주세요. (필수)
                                    <input
                                        data-autofocus
                                        required
                                        disabled={isLeaving}
                                        value={leaveConfirmation}
                                        autoComplete="off"
                                        onChange={event => {
                                            setLeaveConfirmation(event.target.value);
                                            setDepartureError('');
                                        }}
                                    />
                                </label>
                            </>
                        )}
                        <div className="workspace-departure-modal__actions">
                            <button
                                type="button"
                                className="workspace-departure-modal__button"
                                disabled={isLeaving}
                                onClick={closeDepartureModal}
                            >
                                취소
                            </button>
                            {departureImpact && (
                                <button
                                    type="button"
                                    className="workspace-departure-modal__button workspace-departure-modal__button--danger"
                                    disabled={isLeaving || leaveConfirmation !== departureWorkspace.name}
                                    onClick={() => void handleWorkspaceLeave()}
                                >
                                    {isLeaving ? '나가는 중...' : '제작팀 나가기'}
                                </button>
                            )}
                        </div>
                    </div>
                </WorkspaceDepartureModal>
            )}
        </main>
    );
}

export default WorkspaceOnboardingPage;
