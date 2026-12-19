import { useListState } from '../../hooks/useListState';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Link, useNavigate } from 'react-router';

import {
    cancelWorkspaceMemberInvitation,
    createWorkspaceMemberInvitation,
    getInvitationEmailError,
    getWorkspaceSentInvitationPage,
    type WorkspaceInvitationListRequest,
    isWorkspaceInvitationExpired,
    getWorkspaceMemberDepartureImpact,
    getWorkspaceMemberPage,
    type WorkspaceMemberListRequest,
    removeWorkspaceMember,
    updateWorkspaceMemberRole
} from '../../api/rest/workspace';
import type { ApiResponse } from '../../api/types';
import type { WorkspaceListPage } from '../../api/workspaces/workspaceListPage';
import { useAuth } from '../../contexts/AuthContext';
import { useWorkspace } from '../../hooks/useWorkspace';
import {
    PROFESSIONAL_ROLE_LABELS,
    PROFESSIONAL_ROLE_OPTIONS
} from '../../professionalRoles';
import type { UserRole } from '../../types/auth';
import type { WorkspaceRole } from '../../types/workspace';
import type {
    WorkspaceDepartureImpact,
    WorkspaceInvitationStatusFilter,
    WorkspaceMember,
    WorkspaceMemberStatus,
    WorkspaceSentInvitation
} from '../../types/workspaceSettings';
import FeedbackMessage, {
    type FeedbackMessageType
} from '../common/FeedbackMessage';
import FilterCard from '../common/FilterCard';
import WorkspaceDepartureBlocker from '../workspace/WorkspaceDepartureBlocker';
import ModalDialog from '../common/ModalDialog';

type MemberManagementProps = {
    workspaceId: number;
    onDirtyChange: (isDirty: boolean) => void;
};

type FeedbackState = {
    type: FeedbackMessageType;
    message: string;
};

const WORKSPACE_ROLE_LABELS: Record<WorkspaceRole, string> = {
    OWNER: '소유자',
    ADMIN: '관리자',
    MEMBER: '멤버'
};

const MEMBER_STATUS_LABELS: Record<WorkspaceMemberStatus, string> = {
    ACTIVE: '활동 중',
    LEFT: '탈퇴',
    REMOVED: '제외됨'
};

const INVITATION_STATUS_LABELS: Record<WorkspaceInvitationStatusFilter, string> = {
    ALL: '전체',
    PENDING: '대기 중',
    ACCEPTED: '수락',
    REJECTED: '거절',
    CANCELLED: '취소',
    EXPIRED: '만료됨'
};

/** ISO 날짜를 사용자의 브라우저 시간대 기준 간결한 날짜로 표시합니다. */
function formatDate(value: string | null) {
    if (!value) {
        return '-';
    }

    return new Intl.DateTimeFormat('ko-KR', {
        dateStyle: 'medium',
        timeStyle: 'short'
    }).format(new Date(value));
}

/** 저장 상태와 만료 시각을 조합해 화면에 표시할 초대 상태를 계산합니다. */
function getInvitationDisplayStatus(
    invitation: WorkspaceSentInvitation
): Exclude<WorkspaceInvitationStatusFilter, 'ALL'> {
    return isWorkspaceInvitationExpired(invitation)
        ? 'EXPIRED'
        : invitation.status;
}

const MEMBER_DEFAULTS: Required<WorkspaceMemberListRequest> = {
    keyword: '', status: 'ACTIVE', professionalRole: 'ALL', workspaceRole: 'ALL'
};
const INVITATION_DEFAULTS: Required<WorkspaceInvitationListRequest> = {
    keyword: '', status: 'PENDING'
};

/** 멤버와 초대의 검색 조건·페이지·요청 순서를 목록별로 분리합니다. */
function useManagementPage<Filters extends object, Item>(
    workspaceId: number,
    actorId: number | undefined,
    defaults: Filters,
    fetchPage: (id: number, query: Filters & { page: number }, actor: number) => Promise<ApiResponse<WorkspaceListPage<Item>>>
) {
    const name = defaults === MEMBER_DEFAULTS ? 'members' : 'invitations';
    const [filters, setFilters] = useListState(name, defaults);
    const [savedPage, setSavedPage] = useListState(name + '.page', 1);
    const targetPage = useRef(savedPage);
    const [result, setResult] = useState<WorkspaceListPage<Item> | null>(null);
    const [loading, setLoading] = useState(true);
    const [error, setError] = useState('');
    const requestId = useRef(0);
    const page = result?.page ?? 1;
    const totalPages = result ? Math.ceil(result.totalCount / result.size) : 0;

    /** 빠른 필터 변경 도중 이전 요청이 늦게 끝나도 현재 결과를 덮지 않습니다. */
    const load = useCallback(async (requestedPage: number) => {
        if (actorId === undefined) return;
        const id = ++requestId.current;
        setLoading(true);
        setError('');
        try {
            const response = await fetchPage(workspaceId, { ...filters, page: requestedPage }, actorId);
            if (id !== requestId.current) return;
            if (!response.success) {
                setError(response.message);
                return;
            }
            targetPage.current = response.data.page;
            setSavedPage(response.data.page);
            setResult(response.data);
            return response.data;
        } catch (cause) {
            if (id !== requestId.current) return;
            console.error(cause);
            setError('목록을 불러오지 못했습니다.');
        } finally {
            if (id === requestId.current) setLoading(false);
        }
    }, [actorId, fetchPage, filters, workspaceId, setSavedPage]);

    useEffect(() => {
        void load(targetPage.current);
    }, [load]);

    return {
        items: result?.items ?? [],
        filters,
        change: (values: Partial<Filters>) => { targetPage.current = 1; setFilters(current => ({ ...current, ...values })); },
        reset: () => { targetPage.current = 1; setFilters({ ...defaults }); },
        resetDisabled: page === 1 && (Object.keys(defaults) as (keyof Filters)[])
            .every(key => defaults[key] === filters[key]),
        loading,
        error,
        page,
        totalPages,
        load
    };
}

/** 한 페이지를 넘는 목록에만 이전·다음 이동을 표시합니다. */
function ManagementPagination({ label, page, totalPages, load }: {
    label: string;
    page: number;
    totalPages: number;
    load: (page: number) => Promise<WorkspaceListPage<unknown> | undefined>;
}) {
    if (totalPages <= 1) return null;
    return (
        <nav className="project-pagination" aria-label={label}>
            <button type="button" disabled={page <= 1} onClick={() => void load(page - 1)}>이전</button>
            <span>{page} / {totalPages}</span>
            <button type="button" disabled={page >= totalPages} onClick={() => void load(page + 1)}>다음</button>
        </nav>
    );
}

/** 목록을 재조회한 뒤에는 같은 멤버의 동작, 다음 멤버의 첫 동작, 목록 제목 순으로 찾습니다. */
function memberFocus(member: WorkspaceMember, action: 'role' | 'remove') {
    const trigger = document.getElementById(`member-${action}-${member.workspaceMemberId}`);
    if (trigger) return trigger;
    // 멤버 API의 workspaceMemberId 오름차순을 유지하므로 이전 페이지로 보정된 경우 다음 대상이 없습니다.
    const next = Array.from(document.querySelectorAll<HTMLElement>('[data-member-id]'))
        .find(item => Number(item.dataset.memberId) > member.workspaceMemberId);
    return next?.querySelector<HTMLElement>('button:enabled') ?? document.getElementById('member-management-title');
}

/**
 * 제작팀 멤버와 발송 초대를 한 탭에서 독립된 목록으로 관리합니다.
 * 서버의 권한 검증을 최종 기준으로 두고 화면에서는 불가능한 액션을 미리 숨깁니다.
 */
function MemberManagement({
    workspaceId,
    onDirtyChange
}: MemberManagementProps) {
    const navigate = useNavigate();
    const { user } = useAuth();
    const { currentWorkspace } = useWorkspace();
    const memberList = useManagementPage(workspaceId, user?.userId, MEMBER_DEFAULTS, getWorkspaceMemberPage);
    const invitationList = useManagementPage(workspaceId, user?.userId, INVITATION_DEFAULTS, getWorkspaceSentInvitationPage);
    const { items: members, loading: membersLoading, error: membersError } = memberList;
    const { items: invitations, loading: invitationsLoading, error: invitationsError } = invitationList;
    const [memberFeedback, setMemberFeedback] =
        useState<FeedbackState | null>(null);
    const [invitationFeedback, setInvitationFeedback] =
        useState<FeedbackState | null>(null);
    const [editingMember, setEditingMember] =
        useState<WorkspaceMember | null>(null);
    const [changedTarget, setChangedTarget] = useState<{
        member: WorkspaceMember;
        action: 'role' | 'remove';
        message: string;
    } | null>(null);
    const [selectedWorkspaceRole, setSelectedWorkspaceRole] =
        useState<WorkspaceRole>('MEMBER');
    const [activeOwnerCount, setActiveOwnerCount] = useState<number | null>(null);
    const [isCheckingOwnerConstraint, setIsCheckingOwnerConstraint] = useState(false);
    const [isOwnerConfirmationOpen, setIsOwnerConfirmationOpen] = useState(false);
    const [restoreRoleSubmit, setRestoreRoleSubmit] = useState(false);
    const [ownerConfirmationEmail, setOwnerConfirmationEmail] = useState('');
    const [removingMember, setRemovingMember] =
        useState<WorkspaceMember | null>(null);
    const [departureMember, setDepartureMember] =
        useState<WorkspaceMember | null>(null);
    const [departureImpact, setDepartureImpact] =
        useState<WorkspaceDepartureImpact | null>(null);
    const [checkingDepartureMemberId, setCheckingDepartureMemberId] =
        useState<number | null>(null);
    const departureRequestId = useRef(0);
    const [ownerRemovalEmail, setOwnerRemovalEmail] = useState('');
    const [isInviteModalOpen, setIsInviteModalOpen] = useState(false);
    const [inviteEmail, setInviteEmail] = useState('');
    const [inviteEmailError, setInviteEmailError] = useState('');
    const [modalError, setModalError] = useState<string | null>(null);
    const [isSubmitting, setIsSubmitting] = useState(false);
    const [cancellingInvitation, setCancellingInvitation] = useState<WorkspaceSentInvitation | null>(null);
    const invitationFocusIdRef = useRef<number | null>(null);
    const inviteEmailRef = useRef<HTMLInputElement>(null);
    const ownerConfirmationRef = useRef<HTMLInputElement>(null);
    const ownerRemovalRef = useRef<HTMLInputElement>(null);

    const actorRole = currentWorkspace?.myRole ?? 'MEMBER';
    const roleFormDirty = editingMember !== null
        && selectedWorkspaceRole !== editingMember.workspaceRole;
    // 소유자 재조회 결과가 다른 대상이나 변경된 권한에 적용되지 않도록 한 단계로 잠급니다.
    const roleFormBusy = isSubmitting || isCheckingOwnerConstraint;
    const inviteFormDirty = isInviteModalOpen && inviteEmail !== '';
    const isDirty = roleFormDirty || inviteFormDirty;
    const ownerConfirmationMatches = editingMember !== null
        && ownerConfirmationEmail.trim().toLocaleLowerCase()
            === editingMember.email.toLocaleLowerCase();
    const isOwnerPromotion = editingMember !== null
        && editingMember.workspaceRole !== 'OWNER'
        && selectedWorkspaceRole === 'OWNER';
    const isEditingLastOwner = editingMember?.workspaceRole === 'OWNER'
        && activeOwnerCount !== null
        && activeOwnerCount <= 1;
    const isRemovingOwner = removingMember?.workspaceRole === 'OWNER';
    const ownerRemovalMatches = removingMember !== null
        && ownerRemovalEmail.trim().toLocaleLowerCase()
            === removingMember.email.toLocaleLowerCase();

    // 탭 이동과 제작팀 전환이 새 모달의 미저장 입력도 기존 공통 경고로 처리하게 합니다.
    useEffect(() => {
        onDirtyChange(isDirty);
    }, [isDirty, onDirtyChange]);

    useEffect(() => () => onDirtyChange(false), [onDirtyChange]);

    /** 화면 필터와 관계없이 전체 활성 소유자 수로 마지막 소유자를 보호합니다. */
    const loadActiveOwnerCount = useCallback(async () => {
        if (!user) throw new Error('로그인이 필요합니다.');
        const response = await getWorkspaceMemberPage(workspaceId, {
            status: 'ACTIVE', workspaceRole: 'OWNER', page: 1, size: 1
        }, user.userId);
        if (!response.success) throw new Error(response.message);
        setActiveOwnerCount(response.data.totalCount);
        return response.data.totalCount;
    }, [workspaceId, user]);

    useEffect(() => {
        void loadActiveOwnerCount().catch(error => {
            console.error(error);
            setActiveOwnerCount(null);
        });
    }, [loadActiveOwnerCount]);

    /** 뒤늦게 완료된 제외 영향 조회가 사용자가 새로 선택한 모달을 덮지 않도록 합니다. */
    const cancelDepartureCheck = () => {
        departureRequestId.current++;
        setCheckingDepartureMemberId(null);
    };

    /** 선택한 멤버의 현재 권한을 복사해 권한 변경 모달을 엽니다. */
    const openRoleModal = (member: WorkspaceMember) => {
        cancelDepartureCheck();
        setRestoreRoleSubmit(false);
        setEditingMember(member);
        setSelectedWorkspaceRole(member.workspaceRole);
        setIsOwnerConfirmationOpen(false);
        setOwnerConfirmationEmail('');
        setModalError(null);
        setMemberFeedback(null);

        // OWNER 편집을 시작할 때 기존 목록 API로 최신 강등 가능 여부를 다시 확인합니다.
        if (member.workspaceRole === 'OWNER') {
            setIsCheckingOwnerConstraint(true);
            void loadActiveOwnerCount()
                .then(ownerCount => {
                    if (ownerCount <= 1) {
                        setSelectedWorkspaceRole('OWNER');
                    }
                })
                .catch(error => {
                    console.error(error);
                    setActiveOwnerCount(null);
                    setModalError(
                        '소유자 권한 상태를 확인하지 못했습니다. 잠시 후 다시 시도해 주세요.'
                    );
                })
                .finally(() => setIsCheckingOwnerConstraint(false));
        }
    };

    /** 입력값이 바뀐 모달은 폐기 확인 뒤에만 닫습니다. */
    const closeEditableModal = useCallback(() => {
        if (isDirty && !window.confirm(
            '저장하지 않은 변경사항이 있습니다. 변경사항을 버리고 닫을까요?'
        )) {
            return;
        }

        setEditingMember(null);
        setIsOwnerConfirmationOpen(false);
        setOwnerConfirmationEmail('');
        setIsInviteModalOpen(false);
        setInviteEmail('');
        setInviteEmailError('');
        setModalError(null);
        onDirtyChange(false);
    }, [isDirty, onDirtyChange]);

    /** 다른 탭에서 대상 권한이 바뀌면 이전 확인과 입력을 폐기하고 갱신된 목록에서 다시 시작합니다. */
    const stopChangedTargetAction = async (member: WorkspaceMember, action: 'role' | 'remove', message: string) => {
        await memberList.load(memberList.page);
        setEditingMember(null);
        setRemovingMember(null);
        setIsOwnerConfirmationOpen(false);
        setOwnerConfirmationEmail('');
        setOwnerRemovalEmail('');
        setChangedTarget({ member, action, message });
        onDirtyChange(false);
    };

    /** 권한 변경 후 멤버 목록을 갱신합니다. 자기 권한은 WorkspaceProvider의 변경 구독으로 반영됩니다. */
    const saveRoleChange = async () => {
        if (!editingMember || !user) {
            return;
        }

        try {
            setIsSubmitting(true);
            setModalError(null);
            const response = await updateWorkspaceMemberRole(
                workspaceId,
                editingMember.workspaceMemberId,
                selectedWorkspaceRole,
                user.userId,
                editingMember.workspaceRole
            );

            if (!response.success) {
                if (response.errorCode === 'WORKSPACE_MEMBER_ROLE_CHANGED') {
                    await stopChangedTargetAction(editingMember, 'role', response.message);
                    return;
                }
                setModalError(response.message);
                return;
            }

            await memberList.load(memberList.page);
            setEditingMember(null);
            setIsOwnerConfirmationOpen(false);
            setOwnerConfirmationEmail('');
            setMemberFeedback({
                type: 'success',
                message: response.message ?? '멤버 권한을 변경했습니다.'
            });
            onDirtyChange(false);
            await loadActiveOwnerCount();
        } catch (error) {
            console.error(error);
            setModalError('멤버 권한을 변경하지 못했습니다.');
        } finally {
            setIsSubmitting(false);
        }
    };

    /**
     * 일반 권한 변경은 바로 저장하고 OWNER 경계를 넘는 변경은 전용 확인 단계로 보냅니다.
     * 승격과 강등 모두 대상 이메일을 다시 확인해야 서버 호출이 실행됩니다.
     */
    const handleRoleSubmit = async (
        event: React.SubmitEvent<HTMLFormElement>
    ) => {
        event.preventDefault();

        if (!editingMember || !roleFormDirty || roleFormBusy) {
            return;
        }

        const crossesOwnerBoundary = editingMember.workspaceRole === 'OWNER'
            || selectedWorkspaceRole === 'OWNER';

        if (crossesOwnerBoundary) {
            setRestoreRoleSubmit(document.activeElement === event.nativeEvent.submitter);
            // OWNER 강등은 이메일 확인을 요구하기 전에 최신 전체 OWNER 수로 먼저 차단합니다.
            if (
                editingMember.workspaceRole === 'OWNER'
                && selectedWorkspaceRole !== 'OWNER'
            ) {
                try {
                    setIsCheckingOwnerConstraint(true);
                    setModalError(null);
                    const latestOwnerCount = await loadActiveOwnerCount();

                    if (latestOwnerCount <= 1) {
                        setModalError(
                            '제작팀에는 소유자가 한 명 이상 필요합니다. 다른 멤버를 소유자로 지정한 뒤 권한을 변경해 주세요.'
                        );
                        return;
                    }
                } catch (error) {
                    console.error(error);
                    setModalError(
                        '소유자 권한 상태를 확인하지 못했습니다. 잠시 후 다시 시도해 주세요.'
                    );
                    return;
                } finally {
                    setIsCheckingOwnerConstraint(false);
                }
            }

            setOwnerConfirmationEmail('');
            setModalError(null);
            setIsOwnerConfirmationOpen(true);
            return;
        }

        void saveRoleChange();
    };

    /** 이메일 확인값이 대상과 일치할 때만 고위험 OWNER 권한 변경을 최종 저장합니다. */
    const handleOwnerConfirmationSubmit = (
        event: React.SubmitEvent<HTMLFormElement>
    ) => {
        event.preventDefault();

        if (!ownerConfirmationMatches) {
            ownerConfirmationRef.current?.focus();
            return;
        }

        void saveRoleChange();
    };

    /** 멤버 제외 전에 최신 이탈 영향을 조회해 차단 또는 확인 모달을 선택합니다. */
    const openRemoveMemberModal = async (member: WorkspaceMember) => {
        if (!user || checkingDepartureMemberId !== null) return;

        const requestId = ++departureRequestId.current;
        try {
            setCheckingDepartureMemberId(member.workspaceMemberId);
            setMemberFeedback(null);
            setModalError(null);
            const response = await getWorkspaceMemberDepartureImpact(
                workspaceId,
                member.workspaceMemberId,
                user.userId
            );
            if (requestId !== departureRequestId.current) return;

            if (!response.success) {
                setMemberFeedback({ type: 'error', message: response.message });
                return;
            }

            if (response.data.isLastActiveOwner
                || response.data.ownedProjects.length > 0) {
                setDepartureMember(member);
                setDepartureImpact(response.data);
                return;
            }

            setRemovingMember(member);
            setOwnerRemovalEmail('');
        } catch (error) {
            if (requestId !== departureRequestId.current) return;
            console.error(error);
            setMemberFeedback({
                type: 'error',
                message: '멤버 제외 영향을 확인하지 못했습니다.'
            });
        } finally {
            if (requestId === departureRequestId.current) setCheckingDepartureMemberId(null);
        }
    };

    /** 확인 모달에서 선택한 멤버를 제외하고 현재 필터 목록을 다시 조회합니다. */
    const handleRemoveMember = async () => {
        if (!removingMember || !user) {
            return;
        }

        if (isRemovingOwner && !ownerRemovalMatches) {
            ownerRemovalRef.current?.focus();
            return;
        }

        try {
            setIsSubmitting(true);
            setModalError(null);
            const response = await removeWorkspaceMember(
                workspaceId,
                removingMember.workspaceMemberId,
                user.userId,
                removingMember.workspaceRole
            );

            if (!response.success) {
                if (response.errorCode === 'WORKSPACE_MEMBER_ROLE_CHANGED') {
                    await stopChangedTargetAction(removingMember, 'remove', response.message);
                    return;
                }
                if (response.errorCode === 'LAST_OWNER_REQUIRED'
                    || response.errorCode === 'PROJECT_MEMBER_STATE_CHANGED'
                    || response.errorCode === 'PROJECT_OWNERSHIP_TRANSFER_REQUIRED') {
                    const impactResponse = await getWorkspaceMemberDepartureImpact(
                        workspaceId,
                        removingMember.workspaceMemberId,
                        user.userId
                    );
                    if (impactResponse.success) {
                        // 경쟁 변경으로 생긴 차단 조건은 오래된 확인 화면 대신 해결 경로로 보여줍니다.
                        setDepartureMember(removingMember);
                        setDepartureImpact(impactResponse.data);
                        setRemovingMember(null);
                        setOwnerRemovalEmail('');
                    }
                }
                setModalError(response.message);
                return;
            }

            await memberList.load(memberList.page);
            setRemovingMember(null);
            setOwnerRemovalEmail('');
            setMemberFeedback({
                type: 'success',
                message: response.message ?? '멤버를 제작팀에서 제외했습니다.'
            });
        } catch (error) {
            console.error(error);
            setModalError('멤버를 제외하지 못했습니다.');
        } finally {
            setIsSubmitting(false);
        }
    };

    /** 이메일 초대를 생성하고 기본값인 유효 대기 목록으로 돌아갑니다. */
    const handleInviteSubmit = async (event: React.SubmitEvent<HTMLFormElement>) => {
        event.preventDefault();

        if (!user) {
            return;
        }

        try {
            setIsSubmitting(true);
            setInviteEmailError('');
            setModalError(null);
            const response = await createWorkspaceMemberInvitation(workspaceId, inviteEmail);

            if (!response.success) {
                const fieldError = getInvitationEmailError(response);
                if (fieldError) {
                    setInviteEmailError(fieldError);
                    window.requestAnimationFrame(() => inviteEmailRef.current?.focus());
                } else {
                    setModalError(response.message);
                }
                return;
            }

            setIsInviteModalOpen(false);
            setInviteEmail('');
            invitationList.change({ status: 'PENDING' });
            setInvitationFeedback({
                type: 'success',
                message: response.message ?? '멤버 초대를 보냈습니다.'
            });
            onDirtyChange(false);
        } catch (error) {
            console.error(error);
            setModalError('멤버 초대를 보내지 못했습니다.');
        } finally {
            setIsSubmitting(false);
        }
    };

    /** 사용자가 확인한 유효 대기 초대를 취소하고 목록 상태를 갱신합니다. */
    const handleCancelInvitation = async (invitation: WorkspaceSentInvitation) => {
        if (isSubmitting || !user) return;

        try {
            setIsSubmitting(true);
            setModalError(null);
            const response = await cancelWorkspaceMemberInvitation(
                workspaceId,
                invitation.invitationId,
                user.userId
            );

            if (!response.success) {
                setModalError(response.message);
                return;
            }

            const refreshed = await invitationList.load(invitationList.page);
            // 대기 목록은 취소한 자리로 다음 페이지의 초대가 올라올 수 있고, 전체 목록에는 취소 행이 남습니다.
            const index = invitations.findIndex(item => item.invitationId === invitation.invitationId);
            if (index >= 0 && refreshed?.page === invitationList.page) {
                const next = refreshed.items.slice(index).find(item => getInvitationDisplayStatus(item) === 'PENDING');
                invitationFocusIdRef.current = next?.invitationId ?? null;
            }
            setCancellingInvitation(null);
            setInvitationFeedback({
                type: 'success',
                message: response.message ?? '멤버 초대를 취소했습니다.'
            });
        } catch (error) {
            console.error(error);
            setModalError('초대를 취소하지 못했습니다.');
        } finally {
            setIsSubmitting(false);
        }
    };

    /** 현재 관리자와 대상 권한을 기준으로 화면에 제외 액션을 노출할지 판단합니다. */
    const canRemoveMember = (member: WorkspaceMember) => {
        if (!user || member.status !== 'ACTIVE' || member.userId === user.userId) {
            return false;
        }

        return actorRole === 'OWNER'
            || (actorRole === 'ADMIN' && member.workspaceRole === 'MEMBER');
    };

    return (
        <div className="settings-member-management">
            <section className="settings-resource" aria-labelledby="member-management-title">
                <div className="settings-resource__header">
                    <div>
                        <h2 id="member-management-title" data-modal-list tabIndex={-1}>멤버 관리</h2>
                        <p>전문 역할과 제작팀 권한, 참여 상태를 확인하고 관리합니다.</p>
                        {actorRole === 'OWNER' && (
                            <p className="settings-member-self-exit-guide">
                                본인은 멤버 목록에서 제외할 수 없습니다. 제작팀을 나가려면{' '}
                                <Link to="/workspaces">제작팀 목록</Link>에서 해당 제작팀의{' '}
                                <code>⋯</code> 메뉴를 이용해 주세요.
                            </p>
                        )}
                    </div>

                    <button
                        type="button"
                        className="settings-button settings-button--primary"
                        id="member-invite-trigger"
                        aria-haspopup="dialog"
                        onClick={() => {
                            cancelDepartureCheck();
                            setInviteEmail('');
                            setInviteEmailError('');
                            setModalError(null);
                            setInvitationFeedback(null);
                            setIsInviteModalOpen(true);
                        }}
                    >
                        멤버 초대
                    </button>
                </div>

                <FilterCard
                    label="멤버 검색 조건"
                    onReset={memberList.reset}
                    resetDisabled={memberList.resetDisabled}
                >
                    <label>
                        <span>이름 또는 이메일</span>
                        <input
                            type="search"
                            value={memberList.filters.keyword}
                            placeholder="멤버 검색"
                            onChange={event => memberList.change({ keyword: event.target.value })}
                        />
                    </label>
                    <label>
                        <span>상태</span>
                        <select
                            value={memberList.filters.status}
                            onChange={event => memberList.change({
                                status: event.target.value as WorkspaceMemberStatus | 'ALL'
                            })}
                        >
                            <option value="ALL">전체</option>
                            {Object.entries(MEMBER_STATUS_LABELS).map(([value, label]) => (
                                <option key={value} value={value}>{label}</option>
                            ))}
                        </select>
                    </label>
                    <label>
                        <span>전문 역할</span>
                        <select
                            value={memberList.filters.professionalRole}
                            onChange={event => memberList.change({
                                professionalRole: event.target.value as UserRole | 'ALL'
                            })}
                        >
                            <option value="ALL">전체</option>
                            {PROFESSIONAL_ROLE_OPTIONS.map(role => (
                                <option key={role.value} value={role.value}>{role.label}</option>
                            ))}
                        </select>
                    </label>
                    <label>
                        <span>제작팀 권한</span>
                        <select
                            value={memberList.filters.workspaceRole}
                            onChange={event => memberList.change({
                                workspaceRole: event.target.value as WorkspaceRole | 'ALL'
                            })}
                        >
                            <option value="ALL">전체</option>
                            {Object.entries(WORKSPACE_ROLE_LABELS).map(([value, label]) => (
                                <option key={value} value={value}>{label}</option>
                            ))}
                        </select>
                    </label>
                </FilterCard>

                {memberFeedback && (
                    <FeedbackMessage type={memberFeedback.type} message={memberFeedback.message} />
                )}

                {membersLoading ? (
                    <p className="settings-state" role="status">멤버를 불러오는 중...</p>
                ) : membersError ? (
                    <div className="settings-state settings-state--error">
                        <FeedbackMessage type="error" message={membersError} />
                        <button type="button" className="settings-button" onClick={() => void memberList.load(memberList.page)}>
                            다시 시도
                        </button>
                    </div>
                ) : members.length === 0 ? (
                    <div className="settings-state">
                        <strong>조건에 맞는 멤버가 없습니다.</strong>
                        <p>검색어나 필터를 바꿔 다시 확인해 주세요.</p>
                    </div>
                ) : (
                    <ul className="settings-member-list">
                        {members.map(member => (
                            <li
                                key={member.workspaceMemberId}
                                data-member-id={member.workspaceMemberId}
                                className={member.status === 'ACTIVE'
                                    ? 'settings-member-card'
                                    : 'settings-member-card settings-member-card--inactive'
                                }
                            >
                                <div className="settings-member-card__identity">
                                    <strong>{member.name}</strong>
                                    <span>{member.email}</span>
                                    <div className="settings-card__badges">
                                        <span className={`settings-badge settings-badge--${member.status === 'ACTIVE' ? 'active' : 'inactive'}`}>
                                            {MEMBER_STATUS_LABELS[member.status]}
                                        </span>
                                        <span className={`settings-badge settings-badge--workspace-role-${member.workspaceRole.toLocaleLowerCase()}`}>
                                            {WORKSPACE_ROLE_LABELS[member.workspaceRole]}
                                        </span>
                                    </div>
                                </div>
                                <div className="settings-member-card__roles">
                                    {member.professionalRoles.map(role => (
                                        <span key={role}>{PROFESSIONAL_ROLE_LABELS[role]}</span>
                                    ))}
                                </div>
                                <div className="settings-member-card__date">
                                    <span>참여일</span>
                                    <strong>{formatDate(member.joinedAt)}</strong>
                                    <span>소유 프로젝트</span>
                                    <strong>{member.ownedProjectCount}개</strong>
                                </div>
                                <div className="settings-member-card__actions">
                                    {actorRole === 'OWNER' && member.status === 'ACTIVE' && (
                                        <button id={`member-role-${member.workspaceMemberId}`} type="button" className="settings-button" onClick={() => openRoleModal(member)}>
                                            권한 변경
                                        </button>
                                    )}
                                    {canRemoveMember(member) && (
                                        <button
                                            id={`member-remove-${member.workspaceMemberId}`}
                                            type="button"
                                            className="settings-button settings-button--danger"
                                            disabled={checkingDepartureMemberId !== null}
                                            onClick={() => void openRemoveMemberModal(member)}
                                        >
                                            {checkingDepartureMemberId === member.workspaceMemberId
                                                ? '확인 중...'
                                                : '제작팀에서 제외'
                                            }
                                        </button>
                                    )}
                                </div>
                            </li>
                        ))}
                    </ul>
                )}
                {!memberList.loading && !memberList.error && (
                    <ManagementPagination label="멤버 목록 페이지" {...memberList} />
                )}
            </section>

            <section className="settings-resource" aria-labelledby="invitation-management-title">
                <div className="settings-resource__header">
                    <div>
                        <h2 id="invitation-management-title" data-modal-list tabIndex={-1}>보낸 초대</h2>
                        <p>멤버 초대의 진행 상태를 확인하고 유효한 대기 초대를 취소합니다.</p>
                    </div>
                </div>

                <FilterCard
                    label="초대 검색 조건"
                    onReset={invitationList.reset}
                    resetDisabled={invitationList.resetDisabled}
                >
                    <label>
                        <span>이메일</span>
                        <input
                            type="search"
                            value={invitationList.filters.keyword}
                            placeholder="초대 이메일 검색"
                            onChange={event => invitationList.change({ keyword: event.target.value })}
                        />
                    </label>
                    <label>
                        <span>상태</span>
                        <select
                            value={invitationList.filters.status}
                            onChange={event => invitationList.change({
                                status: event.target.value as WorkspaceInvitationStatusFilter
                            })}
                        >
                            {Object.entries(INVITATION_STATUS_LABELS).map(([value, label]) => (
                                <option key={value} value={value}>{label}</option>
                            ))}
                        </select>
                    </label>
                </FilterCard>

                {invitationFeedback && (
                    <FeedbackMessage type={invitationFeedback.type} message={invitationFeedback.message} />
                )}

                {invitationsLoading ? (
                    <p className="settings-state" role="status">초대 내역을 불러오는 중...</p>
                ) : invitationsError ? (
                    <div className="settings-state settings-state--error">
                        <FeedbackMessage type="error" message={invitationsError} />
                        <button type="button" className="settings-button" onClick={() => void invitationList.load(invitationList.page)}>
                            다시 시도
                        </button>
                    </div>
                ) : invitations.length === 0 ? (
                    <div className="settings-state">
                        <strong>조건에 맞는 초대가 없습니다.</strong>
                        <p>다른 상태 또는 이메일로 확인해 주세요.</p>
                    </div>
                ) : (
                    <ul className="settings-invitation-list">
                        {invitations.map(invitation => {
                            const displayStatus = getInvitationDisplayStatus(invitation);

                            return (
                                <li key={invitation.invitationId} className="settings-invitation-card">
                                    <div>
                                        <strong>{invitation.email}</strong>
                                        <span>초대 {formatDate(invitation.sentAt)}</span>
                                    </div>
                                    <span className={`settings-badge settings-badge--invitation-${displayStatus.toLocaleLowerCase()}`}>
                                        {INVITATION_STATUS_LABELS[displayStatus]}
                                    </span>
                                    <span className="settings-invitation-card__expires">
                                        만료 {formatDate(invitation.expiresAt)}
                                    </span>
                                    {displayStatus === 'PENDING' && (
                                        <button
                                            id={`invite-cancel-${invitation.invitationId}`}
                                            type="button"
                                            className="settings-button settings-button--danger"
                                            onClick={() => {
                                                cancelDepartureCheck();
                                                setModalError(null);
                                                invitationFocusIdRef.current = invitation.invitationId;
                                                setCancellingInvitation(invitation);
                                            }}
                                        >
                                            초대 취소
                                        </button>
                                    )}
                                </li>
                            );
                        })}
                    </ul>
                )}
                {!invitationList.loading && !invitationList.error && (
                    <ManagementPagination label="초대 목록 페이지" {...invitationList} />
                )}
            </section>

            {changedTarget && (
                <ModalDialog
                    titleId="member-role-changed-title"
                    title={`${changedTarget.member.name} 님의 권한이 변경되었습니다`}
                    description={changedTarget.message}
                    focusFallback={() => memberFocus(changedTarget.member, changedTarget.action)}
                    onRequestClose={() => setChangedTarget(null)}
                >
                    <div className="settings-form__actions">
                        <button data-autofocus type="button" className="settings-button" onClick={() => setChangedTarget(null)}>
                            목록으로 돌아가기
                        </button>
                    </div>
                </ModalDialog>
            )}

            {editingMember && !isOwnerConfirmationOpen && (
                <ModalDialog
                    focusFallback={() => memberFocus(editingMember, 'role')}
                    closeDisabled={roleFormBusy}
                    titleId="member-role-form-title"
                    title="제작팀 권한 변경"
                    description="전문 역할은 유지하고 제작팀 안에서의 관리 권한만 변경합니다."
                    onRequestClose={closeEditableModal}
                >
                    <form className="settings-form" onSubmit={handleRoleSubmit}>
                        {modalError && <FeedbackMessage type="error" message={modalError} />}
                        <p className="settings-form__subject">
                            <strong>{editingMember.name}</strong>
                            <span>{editingMember.email}</span>
                        </p>
                        <div className="settings-field">
                            <label htmlFor="member-workspace-role">제작팀 권한 <span>필수</span></label>
                            {/* 첫 조회 때는 선택지 잠금으로 초기 포커스를 유지하고 저장 전 재조회 때는 선택값을 고정합니다. */}
                            <select
                                data-autofocus={!restoreRoleSubmit || undefined}
                                required
                                id="member-workspace-role"
                                value={selectedWorkspaceRole}
                                disabled={isSubmitting || (isCheckingOwnerConstraint && roleFormDirty)}
                                onChange={event => setSelectedWorkspaceRole(
                                    event.target.value as WorkspaceRole
                                )}
                            >
                                {Object.entries(WORKSPACE_ROLE_LABELS).map(([value, label]) => (
                                    <option
                                        key={value}
                                        value={value}
                                        disabled={editingMember.workspaceRole === 'OWNER'
                                            && value !== 'OWNER'
                                            && (isCheckingOwnerConstraint || activeOwnerCount === null || activeOwnerCount <= 1)
                                        }
                                    >
                                        {label}
                                    </option>
                                ))}
                            </select>
                        </div>
                        {editingMember.workspaceRole === 'OWNER'
                            && isCheckingOwnerConstraint && (
                            <p className="settings-form__notice" role="status">
                                소유자 권한 상태를 확인하고 있습니다.
                            </p>
                        )}
                        {isEditingLastOwner && (
                            <FeedbackMessage
                                type="warning"
                                message="제작팀에는 소유자가 한 명 이상 필요합니다. 다른 멤버를 소유자로 지정한 뒤 권한을 변경해 주세요."
                            />
                        )}
                        <p className="settings-form__notice">
                            소유자 권한은 다른 소유자만 부여할 수 있으며 제작팀에는 활동 중인 소유자가 한 명 이상 필요합니다.
                        </p>
                        <div className="settings-form__actions">
                            <button type="button" className="settings-button" disabled={roleFormBusy} onClick={closeEditableModal}>취소</button>
                            <button type="submit" data-autofocus={restoreRoleSubmit || undefined} className="settings-button settings-button--primary" disabled={roleFormBusy || isEditingLastOwner || !roleFormDirty}>
                                {isCheckingOwnerConstraint
                                    ? '확인 중...'
                                    : isSubmitting ? '저장 중...' : '변경 저장'
                                }
                            </button>
                        </div>
                    </form>
                </ModalDialog>
            )}

            {editingMember && isOwnerConfirmationOpen && (
                <ModalDialog
                    focusFallback={() => memberFocus(editingMember, 'role')}
                    closeDisabled={isSubmitting}
                    titleId="owner-role-confirmation-title"
                    title={isOwnerPromotion
                        ? '소유자 권한을 부여할까요?'
                        : '소유자 권한을 해제할까요?'
                    }
                    description="제작팀의 핵심 관리 권한이 바뀌는 작업입니다. 대상을 다시 확인해 주세요."
                    onRequestClose={() => {
                        if (!isSubmitting) {
                            setIsOwnerConfirmationOpen(false);
                            setOwnerConfirmationEmail('');
                            setModalError(null);
                        }
                    }}
                >
                    <form
                        className={`settings-form settings-owner-confirmation settings-owner-confirmation--${isOwnerPromotion ? 'promotion' : 'demotion'}`}
                        onSubmit={handleOwnerConfirmationSubmit}
                        noValidate
                    >
                        <div className="settings-owner-confirmation__warning">
                            <span aria-hidden="true">{isOwnerPromotion ? '👑' : '⚠️'}</span>
                            <div>
                                <strong>
                                    {WORKSPACE_ROLE_LABELS[editingMember.workspaceRole]}
                                    {' → '}
                                    {WORKSPACE_ROLE_LABELS[selectedWorkspaceRole]}
                                </strong>
                                <p>
                                    {isOwnerPromotion
                                        ? `${editingMember.name} 님은 다른 멤버의 권한 변경과 소유자 지정 등 제작팀의 모든 관리 권한을 갖게 됩니다.`
                                        : `${editingMember.name} 님은 더 이상 다른 멤버의 권한과 소유자를 관리할 수 없습니다.`
                                    }
                                </p>
                            </div>
                        </div>

                        {!isOwnerPromotion && editingMember.userId === user?.userId && (
                            <FeedbackMessage
                                type="warning"
                                message="변경 후에는 다른 소유자만 소유자 권한을 다시 부여할 수 있습니다."
                            />
                        )}

                        {modalError && <FeedbackMessage type="error" message={modalError} />}

                        <div className="settings-field">
                            <label htmlFor="owner-confirmation-email">
                                확인을 위해 <strong>{editingMember.email}</strong>을 입력해 주세요. (필수)
                            </label>
                            <input
                                ref={ownerConfirmationRef}
                                data-autofocus
                                id="owner-confirmation-email"
                                required
                                type="email"
                                value={ownerConfirmationEmail}
                                autoComplete="off"
                                spellCheck={false}
                                disabled={isSubmitting}
                                onChange={event => {
                                    setOwnerConfirmationEmail(event.target.value);
                                    setModalError(null);
                                }}
                            />
                        </div>

                        <div className="settings-form__actions">
                            <button
                                type="button"
                                className="settings-button"
                                disabled={isSubmitting}
                                onClick={() => {
                                    setIsOwnerConfirmationOpen(false);
                                    setOwnerConfirmationEmail('');
                                    setModalError(null);
                                }}
                            >
                                돌아가기
                            </button>
                            <button
                                type="submit"
                                className={isOwnerPromotion
                                    ? 'settings-button settings-button--owner-promotion'
                                    : 'settings-button settings-button--danger'
                                }
                                disabled={isSubmitting || !ownerConfirmationMatches}
                            >
                                {isSubmitting
                                    ? '변경 중...'
                                    : isOwnerPromotion
                                        ? '소유자로 변경'
                                        : '소유자 권한 해제'
                                }
                            </button>
                        </div>
                    </form>
                </ModalDialog>
            )}

            {departureMember && departureImpact && (
                <WorkspaceDepartureBlocker
                    focusFallback={() => memberFocus(departureMember, 'remove')}
                    workspaceName={currentWorkspace?.name ?? '현재 제작팀'}
                    targetName={departureMember.name}
                    impact={departureImpact}
                    switchesWorkspace={false}
                    onOpenProject={(project, destination) => {
                        setDepartureMember(null);
                        setDepartureImpact(null);
                        navigate(destination === 'MEMBERS'
                            ? `/projects/${project.projectId}/members`
                            : `/projects/${project.projectId}`
                        );
                    }}
                    onClose={() => {
                        setDepartureMember(null);
                        setDepartureImpact(null);
                        setModalError(null);
                    }}
                />
            )}

            {removingMember && (
                <ModalDialog
                    focusFallback={() => memberFocus(removingMember, 'remove')}
                    closeDisabled={isSubmitting}
                    titleId="member-remove-title"
                    title={isRemovingOwner
                        ? '소유자를 제작팀에서 제외할까요?'
                        : '제작팀에서 멤버 제외'
                    }
                    description={isRemovingOwner
                        ? '제작팀의 핵심 관리 권한과 접근을 함께 중단하는 작업입니다.'
                        : '멤버의 과거 작업 이력은 유지되고 제작팀 접근만 중단됩니다.'
                    }
                    onRequestClose={() => {
                        if (!isSubmitting) {
                            setRemovingMember(null);
                            setOwnerRemovalEmail('');
                            setModalError(null);
                        }
                    }}
                >
                    <div className={isRemovingOwner
                        ? 'settings-confirmation settings-owner-confirmation settings-owner-confirmation--demotion'
                        : 'settings-confirmation'
                    }>
                        {modalError && <FeedbackMessage type="error" message={modalError} />}
                        {isRemovingOwner ? (
                            <>
                                <div className="settings-owner-confirmation__warning">
                                    <span aria-hidden="true">⚠️</span>
                                    <div>
                                        <strong>소유자 → 제외됨</strong>
                                        <p>
                                            {removingMember.name} 님은 즉시 제작팀 접근과 모든 관리 권한을 잃게 됩니다. 과거 작업 이력은 유지됩니다.
                                        </p>
                                    </div>
                                </div>
                                <div className="settings-field">
                                    <label htmlFor="owner-removal-email">
                                        확인을 위해 <strong>{removingMember.email}</strong>을 입력해 주세요. (필수)
                                    </label>
                                    <input
                                        ref={ownerRemovalRef}
                                        data-autofocus
                                        id="owner-removal-email"
                                        required
                                        type="email"
                                        value={ownerRemovalEmail}
                                        autoComplete="off"
                                        spellCheck={false}
                                        disabled={isSubmitting}
                                        onChange={event => {
                                            setOwnerRemovalEmail(event.target.value);
                                            setModalError(null);
                                        }}
                                    />
                                </div>
                            </>
                        ) : (
                            <>
                                <p><strong>{removingMember.name}</strong> 님을 제작팀에서 제외할까요?</p>
                                <p>제외된 멤버는 새 초대를 수락하면 일반 멤버로 다시 참여할 수 있습니다.</p>
                            </>
                        )}
                        <div className="settings-form__actions">
                            <button
                                type="button"
                                className="settings-button"
                                disabled={isSubmitting}
                                onClick={() => {
                                    setRemovingMember(null);
                                    setOwnerRemovalEmail('');
                                }}
                            >
                                취소
                            </button>
                            <button
                                type="button"
                                className="settings-button settings-button--danger"
                                disabled={isSubmitting || (isRemovingOwner && !ownerRemovalMatches)}
                                onClick={() => void handleRemoveMember()}
                            >
                                {isSubmitting
                                    ? '제외 중...'
                                    : isRemovingOwner ? '소유자를 제작팀에서 제외' : '제작팀에서 제외'
                                }
                            </button>
                        </div>
                    </div>
                </ModalDialog>
            )}

            {cancellingInvitation && (
                <ModalDialog
                    titleId="invitation-cancel-title"
                    title="초대 취소"
                    description={`${cancellingInvitation.email} 주소로 보낸 초대를 취소할까요?`}
                    closeDisabled={isSubmitting}
                    focusFallback={() => document.getElementById(`invite-cancel-${invitationFocusIdRef.current}`)
                        ?? document.getElementById('invitation-management-title')}
                    onRequestClose={() => setCancellingInvitation(null)}
                >
                    <div className="settings-confirmation">
                        {modalError && <FeedbackMessage type="error" message={modalError} />}
                        <div className="settings-form__actions">
                            <button data-autofocus type="button" className="settings-button" disabled={isSubmitting} onClick={() => setCancellingInvitation(null)}>닫기</button>
                            <button type="button" className="settings-button settings-button--danger" disabled={isSubmitting} onClick={() => void handleCancelInvitation(cancellingInvitation)}>
                                {isSubmitting ? '취소 중...' : '초대 취소'}
                            </button>
                        </div>
                    </div>
                </ModalDialog>
            )}

            {isInviteModalOpen && (
                <ModalDialog
                    closeDisabled={isSubmitting}
                    titleId="member-invite-title"
                    focusFallback={() => document.getElementById('member-invite-trigger')}
                    title="멤버 초대"
                    description="이메일로 초대하며 수락한 사용자는 일반 멤버로 참여합니다."
                    onRequestClose={closeEditableModal}
                >
                    <form className="settings-form" onSubmit={handleInviteSubmit} noValidate>
                        {modalError && <FeedbackMessage type="error" message={modalError} />}
                        <div className="settings-field">
                            <label htmlFor="member-invite-email">이메일 <span>필수</span></label>
                            <input
                                ref={inviteEmailRef}
                                data-autofocus
                                id="member-invite-email"
                                required
                                type="email"
                                value={inviteEmail}
                                maxLength={255}
                                disabled={isSubmitting}
                                aria-invalid={Boolean(inviteEmailError)}
                                aria-describedby={inviteEmailError ? 'member-invite-email-error' : undefined}
                                onChange={event => {
                                    setInviteEmail(event.target.value);
                                    setInviteEmailError('');
                                    setModalError(null);
                                }}
                            />
                            {inviteEmailError && (
                                <p id="member-invite-email-error" className="settings-field__error" role="alert">{inviteEmailError}</p>
                            )}
                        </div>
                        <div className="settings-form__actions">
                            <button type="button" className="settings-button" disabled={isSubmitting} onClick={closeEditableModal}>취소</button>
                            <button type="submit" className="settings-button settings-button--primary" disabled={isSubmitting}>
                                {isSubmitting ? '초대 중...' : '초대 보내기'}
                            </button>
                        </div>
                    </form>
                </ModalDialog>
            )}
        </div>
    );
}

export default MemberManagement;
