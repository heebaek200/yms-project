import type { AuthUser } from '../../types/auth';
import { createMockChatAdapter } from '../chat/mockChatAdapter';
import { getWorkspaceProject } from '../projects/projects';
import { getProjectTask } from '../projects/projectTasks';
import { getMySettlement } from '../settlements/mySettlements';
import { getWorkspaceSettlement } from '../settlements/settlements';
import {
    getWorkspaceInvitations,
    isWorkspaceInvitationExpired
} from '../workspaces/invitations';
import { findActiveWorkspaceMemberByUserId } from '../workspaces/members';
import type { NotificationItem } from './notifications';

export type NotificationDestination =
    | { kind: 'ready'; path: string; workspaceId: number | null }
    | { kind: 'read-only' | 'blocked'; message: string };

const INVALID_TARGET_MESSAGE = '알림의 이동 정보가 올바르지 않습니다.';
const TERMINAL_INVITATION_MESSAGE = '이미 처리되었거나 만료된 초대입니다.';
const BLOCKED_TARGET_MESSAGE = '알림 대상을 확인할 수 없습니다. 접근 권한을 확인하거나 잠시 후 다시 시도해 주세요.';

/** JSON 대상 ID가 null 또는 안전한 양의 정수인지 확인합니다. */
function isNullableTargetId(value: unknown): value is number | null {
    return value === null
        || (typeof value === 'number'
            && Number.isSafeInteger(value)
            && value > 0);
}

/** 유형별 필수·비사용 대상 ID 조합을 API 계약과 동일하게 검증합니다. */
function hasValidTargetShape(notification: NotificationItem): boolean {
    const {
        workspaceId,
        projectId,
        taskId,
        settlementId,
        workspaceInvitationId
    } = notification;

    if (![workspaceId, projectId, taskId, settlementId, workspaceInvitationId]
        .every(isNullableTargetId)) {
        return false;
    }

    switch (notification.notificationType) {
        case 'TASK_UPDATE':
            return workspaceId !== null
                && projectId !== null
                && settlementId === null
                && workspaceInvitationId === null;
        case 'NEW_CHAT':
            return workspaceId !== null
                && projectId !== null
                && taskId === null
                && settlementId === null
                && workspaceInvitationId === null;
        case 'WORKSPACE_INVITATION':
            return projectId === null
                && taskId === null
                && settlementId === null
                && workspaceInvitationId !== null;
        case 'SETTLEMENT_UPDATE':
            return workspaceId !== null
                && projectId === null
                && taskId === null
                && settlementId !== null
                && workspaceInvitationId === null;
        default:
            return false;
    }
}

/** 노출 가능한 상세 원인을 구분하지 않는 공통 접근 실패 결과를 반환합니다. */
function blocked(): NotificationDestination {
    return { kind: 'blocked', message: BLOCKED_TARGET_MESSAGE };
}

/** 잘못되었거나 더 이상 처리할 필요가 없는 알림 결과를 반환합니다. */
function readOnly(message = INVALID_TARGET_MESSAGE): NotificationDestination {
    return { kind: 'read-only', message };
}

/** Task 알림의 최신 Workspace·Project·Task 조회 권한과 소속을 확인합니다. */
async function resolveTaskDestination(
    notification: NotificationItem,
    user: AuthUser
): Promise<NotificationDestination> {
    const workspaceId = notification.workspaceId as number;
    const projectId = notification.projectId as number;
    const member = findActiveWorkspaceMemberByUserId(workspaceId, user.userId);
    if (!member) return blocked();

    const context = {
        userId: user.userId,
        userName: user.name,
        workspaceRole: member.workspaceRole
    };
    const result = notification.taskId === null
        ? await getWorkspaceProject(workspaceId, projectId, context)
        : await getProjectTask(workspaceId, projectId, notification.taskId, context);
    const latestMember = findActiveWorkspaceMemberByUserId(workspaceId, user.userId);

    if (!result.success
        || !latestMember
        || latestMember.workspaceRole !== member.workspaceRole) {
        return blocked();
    }

    return {
        kind: 'ready',
        path: notification.taskId === null
            ? `/projects/${projectId}`
            : `/projects/${projectId}/tasks?taskId=${notification.taskId}`,
        workspaceId
    };
}

/** 채팅방 단건 조회를 사용해 현재 Project 참여 권한을 확인합니다. */
async function resolveChatDestination(
    notification: NotificationItem,
    user: AuthUser
): Promise<NotificationDestination> {
    const workspaceId = notification.workspaceId as number;
    const projectId = notification.projectId as number;
    const result = await createMockChatAdapter({
        workspaceId,
        userId: user.userId
    }).getRoom(projectId);

    return result.success
        ? { kind: 'ready', path: `/messenger?projectId=${projectId}`, workspaceId }
        : blocked();
}

/** 초대 수신자·저장 상태·만료 시각을 확인하고 Workspace 선택을 유지합니다. */
async function resolveInvitationDestination(
    notification: NotificationItem,
    user: AuthUser
): Promise<NotificationDestination> {
    const invitationId = notification.workspaceInvitationId as number;
    const response = await getWorkspaceInvitations(user.email, { status: 'ALL' });
    const invitation = response.data.find(item => item.invitationId === invitationId);

    if (!invitation) return blocked();
    if (notification.workspaceId !== null
        && notification.workspaceId !== invitation.workspaceId) {
        return readOnly();
    }
    if (invitation.status !== 'PENDING'
        || isWorkspaceInvitationExpired(invitation)) {
        return readOnly(TERMINAL_INVITATION_MESSAGE);
    }

    return {
        kind: 'ready',
        path: `/workspaces?invitationId=${invitationId}`,
        workspaceId: null
    };
}

/** 최신 Workspace 역할과 정산 귀속에 맞는 관리 또는 본인 상세를 확인합니다. */
async function resolveSettlementDestination(
    notification: NotificationItem,
    user: AuthUser
): Promise<NotificationDestination> {
    const workspaceId = notification.workspaceId as number;
    const settlementId = notification.settlementId as number;
    const member = findActiveWorkspaceMemberByUserId(workspaceId, user.userId);
    if (!member) return blocked();

    if (member.workspaceRole === 'OWNER' || member.workspaceRole === 'ADMIN') {
        const response = await getWorkspaceSettlement(
            workspaceId,
            user.userId,
            settlementId
        );
        return response.success
            ? {
                kind: 'ready',
                path: `/workspace/settlements?settlementId=${settlementId}`,
                workspaceId
            }
            : blocked();
    }

    const response = await getMySettlement(workspaceId, settlementId);
    return response.success
        ? {
            kind: 'ready',
            path: `/my/settlements?settlementId=${settlementId}`,
            workspaceId
        }
        : blocked();
}

/**
 * 알림 대상의 최신 권한과 귀속을 확인해 읽음·라우팅과 분리된 목적지만 반환합니다.
 * 누락·잘못된 ID는 소비 가능한 read-only로, 부재·권한·일시 실패는 공통 blocked로 숨깁니다.
 */
export async function resolveNotificationDestination(
    notification: NotificationItem,
    user: AuthUser
): Promise<NotificationDestination> {
    if (!hasValidTargetShape(notification)) return readOnly();

    try {
        switch (notification.notificationType) {
            case 'TASK_UPDATE':
                return await resolveTaskDestination(notification, user);
            case 'NEW_CHAT':
                return await resolveChatDestination(notification, user);
            case 'WORKSPACE_INVITATION':
                return await resolveInvitationDestination(notification, user);
            case 'SETTLEMENT_UPDATE':
                return await resolveSettlementDestination(notification, user);
            default:
                return readOnly();
        }
    } catch {
        return blocked();
    }
}
