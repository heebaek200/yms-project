import type { ApiFailureResponse } from '../types';
import type { WorkspaceSentInvitation } from '../../types/workspaceSettings';
import type * as Members from '../workspaces/members';
import type * as Channels from '../workspaces/channels';
import type * as Tasks from '../workspaces/taskTypes';
import type * as Sent from '../workspaces/memberInvitations';
import type * as Invitations from '../workspaces/invitations';
import type * as Teams from '../workspaces/workspaces';
import type { WorkspaceInvitation, WorkspaceSummary } from '../../types/workspace';
import { membershipEvent, read, send, workspace } from './request';

export type { WorkspaceMemberListRequest, WorkspaceMemberPageRequest } from '../workspaces/members';
export type { WorkspaceInvitationListRequest } from '../workspaces/memberInvitations';
export type { CreateWorkspaceRequest } from '../workspaces/workspaces';

/** 목록과 초대의 사용자 범위는 인증된 서버 세션으로만 결정한다. */
export const getWorkspaces = () => read<WorkspaceSummary[]>('/workspaces');
export const createWorkspace: typeof Teams.createWorkspace = request => send('/workspaces', 'POST', request);
export const getPendingWorkspaceInvitations = () => read<WorkspaceInvitation[]>('/workspace-invitations', { status: 'PENDING' });
export const acceptWorkspaceInvitation = (id: number): ReturnType<typeof Invitations.acceptWorkspaceInvitation> =>
    send('/workspace-invitations/' + id + '/accept', 'POST');
export const rejectWorkspaceInvitation = (id: number): ReturnType<typeof Invitations.rejectWorkspaceInvitation> =>
    send('/workspace-invitations/' + id + '/reject', 'POST');

/** 일반 멤버도 자신의 탈퇴 영향만 조회할 수 있도록 상세의 멤버십 ID를 사용한다. */
export const getSelf = (id: number) => read<{ myWorkspaceMemberId: number }>(workspace(id));
export const getWorkspaceMemberPage: typeof Members.getWorkspaceMemberPage = (id, query) =>
    send(workspace(id) + '/members', 'GET', undefined, query);
export const getWorkspaceMemberDepartureImpact: typeof Members.getWorkspaceMemberDepartureImpact = (id, member) =>
    send(workspace(id) + '/members/' + member + '/departure-impact');
export const leaveWorkspace: typeof Members.leaveWorkspace = id => send(workspace(id) + '/members/me', 'DELETE');
/**
 * 확인창을 연 뒤 승격된 대상에게 이전 동작을 적용하지 않도록 저장 직전에 역할을 재조회한다.
 * 최종 권한과 마지막 소유자 제약은 서버가 판정한다.
 */
async function changeMember(id: number, member: number, actor: number,
    reviewedRole?: WorkspaceSummary['myRole'], workspaceRole?: WorkspaceSummary['myRole']): Promise<Members.WorkspaceMemberResponse> {
    if (reviewedRole) {
        const latest = await getWorkspaceMemberPage(id, { workspaceMemberId: member, status: 'ACTIVE' }, actor);
        if (!latest.success) return latest;
        if (latest.data.items[0]?.workspaceRole !== reviewedRole) return {
            success: false, errorCode: 'WORKSPACE_MEMBER_ROLE_CHANGED',
            message: '멤버 권한이 변경되었습니다. 목록에서 다시 확인해 주세요.', errors: null
        };
    }
    const url = workspace(id) + '/members/' + member;
    const response = await send<import('../../types/workspaceSettings').WorkspaceMember>(
        url, workspaceRole ? 'PATCH' : 'DELETE', workspaceRole ? { workspaceRole } : undefined);
    if (response.success) window.dispatchEvent(new Event(membershipEvent));
    return response;
}

export const updateWorkspaceMemberRole: typeof Members.updateWorkspaceMemberRole = (id, member, role, actor, previous) =>
    changeMember(id, member, actor, previous, role);
export const removeWorkspaceMember: typeof Members.removeWorkspaceMember = (id, member, actor, previous) =>
    changeMember(id, member, actor, previous);

/** 메일 발송 실패 시에도 생성된 초대와 서버 안내를 함께 반환한다. */
export const getWorkspaceSentInvitationPage: typeof Sent.getWorkspaceSentInvitationPage = (id, query) =>
    send(workspace(id) + '/invitations', 'GET', undefined, query);
export const createWorkspaceMemberInvitation = (id: number, email: string) =>
    send<WorkspaceSentInvitation>(workspace(id) + '/invitations', 'POST', { email: email.trim() });
export const cancelWorkspaceMemberInvitation: typeof Sent.cancelWorkspaceMemberInvitation = (_id, invitation) =>
    send('/workspace-invitations/' + invitation, 'DELETE');

/** 채널과 작업 종류는 활성 여부를 포함한 조회 조건을 그대로 사용한다. */
export const getWorkspaceChannels: typeof Channels.getWorkspaceChannels = (id, _user, query) =>
    send(workspace(id) + '/channels', 'GET', undefined, query);
export const createWorkspaceChannel: typeof Channels.createWorkspaceChannel = (id, _user, body) =>
    send(workspace(id) + '/channels', 'POST', body);
export const updateWorkspaceChannel: typeof Channels.updateWorkspaceChannel = (id, _user, channel, body) =>
    send(workspace(id) + '/channels/' + channel, 'PATCH', body);
export const deleteWorkspaceChannel: typeof Channels.deleteWorkspaceChannel = (id, _user, channel) =>
    send(workspace(id) + '/channels/' + channel, 'DELETE');
export const getWorkspaceTaskTypes: typeof Tasks.getWorkspaceTaskTypes = (id, _user, query) =>
    send(workspace(id) + '/task-types', 'GET', undefined, query);
export const createWorkspaceTaskType: typeof Tasks.createWorkspaceTaskType = (id, _user, body) =>
    send(workspace(id) + '/task-types', 'POST', body);
export const updateWorkspaceTaskType: typeof Tasks.updateWorkspaceTaskType = (id, _user, taskType, body) =>
    send(workspace(id) + '/task-types/' + taskType, 'PATCH', body);
export const deleteWorkspaceTaskType: typeof Tasks.deleteWorkspaceTaskType = (id, _user, taskType) =>
    send(workspace(id) + '/task-types/' + taskType, 'DELETE');

/** 대시보드의 관리자 지표와 일정 필터는 서버에서 계산한다. */
export const getDashboardSummary: typeof import('../dashboard/summary').getDashboardSummary =
    id => send(workspace(id) + '/dashboard/summary');
export const getDashboardOperations: typeof import('../dashboard/operations').getDashboardOperations =
    id => send(workspace(id) + '/dashboard/operations');
export const getDashboardSchedule: typeof import('../dashboard/schedule').getDashboardSchedule =
    (id, query) => send(workspace(id) + '/dashboard/schedule', 'GET', undefined, query);

/** 필드 오류가 없는 중복 응답도 이메일 입력과 연결하고 권한·서비스 오류는 폼에 남깁니다. */
export function getInvitationEmailError(response: ApiFailureResponse): string | undefined {
    const reason = response.errors?.find(error => error.field === 'email')?.reason;
    if (reason) return reason;

    // 기존 Mock과 REST 명세가 같은 중복 사유에 서로 다른 코드를 사용합니다.
    const duplicate = ['WORKSPACE_MEMBER_ALREADY_ACTIVE', 'WORKSPACE_INVITATION_ALREADY_PENDING',
        'ALREADY_WORKSPACE_MEMBER', 'PENDING_INVITATION_EXISTS'].includes(response.errorCode);
    return duplicate ? response.message : undefined;
}

/** PENDING 초대의 현재 만료 여부를 서버와 같은 시점 기준으로 판정합니다. */
export function isWorkspaceInvitationExpired(
    invitation: Pick<WorkspaceSentInvitation, 'status' | 'expiresAt'>
) {
    return invitation.status === 'PENDING'
        && Date.parse(invitation.expiresAt) <= Date.now();
}

export type * from '../dashboard/summary';
export type * from '../dashboard/schedule';
export type * from '../dashboard/operations';
export type { SaveChannelRequest, UpdateChannelRequest } from '../workspaces/channels';
export type { SaveTaskTypeRequest, UpdateTaskTypeRequest } from '../workspaces/taskTypes';
