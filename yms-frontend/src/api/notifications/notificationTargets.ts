import type { AuthUser } from '../../types/auth';
import { getChatRoom } from '../chat/realtimeChat';
import { getWorkspaceProject, getProjectTask } from '../rest/projects';
import { getMySettlement, getWorkspaceSettlement } from '../rest/settlements';
import { getWorkspaces } from '../rest/workspace';
import { read } from '../rest/request';
import type { WorkspaceInvitation } from '../../types/workspace';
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

const targets = {
    role: async (workspace: number) => (await getWorkspaces()).find(row => row.workspaceId === workspace)?.myRole,
    getWorkspaceProject, getProjectTask, getChatRoom, getMySettlement, getWorkspaceSettlement,
    invitations: () => read<WorkspaceInvitation[]>('/workspace-invitations', { status: 'ALL' })
};

/** 현재 세션에서 읽을 수 있는 대상과 제작팀 귀속을 이동 직전까지 다시 확인한다. */
export async function resolveNotificationDestination(
    notification: NotificationItem, user: AuthUser, api = targets
): Promise<NotificationDestination> {
    if (!hasValidTargetShape(notification)) return readOnly();
    const workspaceId = notification.workspaceId as number;
    const projectId = notification.projectId as number;
    const settlementId = notification.settlementId as number;
    try {
        if (notification.notificationType === 'WORKSPACE_INVITATION') {
            const id = notification.workspaceInvitationId;
            const invitation = (await api.invitations()).find(item => item.invitationId === id);
            if (!invitation) return blocked();
            if (workspaceId !== null && workspaceId !== invitation.workspaceId) return readOnly();
            if (invitation.status !== 'PENDING' || !invitation.expiresAt || !(Date.parse(invitation.expiresAt) > Date.now())) {
                return readOnly(TERMINAL_INVITATION_MESSAGE);
            }
            return { kind: 'ready', path: '/workspaces?invitationId=' + id, workspaceId: null };
        }

        const role = await api.role(workspaceId);
        if (!role) return blocked();
        let path: string;
        if (notification.notificationType === 'TASK_UPDATE') {
            const context = { userId: user.userId, userName: user.name, workspaceRole: role };
            const project = await api.getWorkspaceProject(workspaceId, projectId, context);
            if (!project.success) return blocked();
            path = '/projects/' + projectId;
            if (notification.taskId !== null) {
                const task = await api.getProjectTask(workspaceId, projectId, notification.taskId, context);
                if (!task.success) return blocked();
                path += '/tasks?taskId=' + notification.taskId;
            }
        } else if (notification.notificationType === 'NEW_CHAT') {
            if (!(await api.getChatRoom(workspaceId, projectId)).success) return blocked();
            path = '/messenger?projectId=' + projectId;
        } else {
            const admin = role === 'OWNER' || role === 'ADMIN';
            const result = admin
                ? await api.getWorkspaceSettlement(workspaceId, user.userId, settlementId)
                : await api.getMySettlement(workspaceId, settlementId);
            if (!result.success) return blocked();
            path = (admin ? '/workspace' : '/my') + '/settlements?settlementId=' + settlementId;
        }
        return { kind: 'ready', path, workspaceId };
    } catch {
        return blocked();
    }
}
