import type { ProjectDetail } from '../../types/project';
import { findActiveWorkspaceMemberByUserId } from '../workspaces/members';

/** 요청에 남은 제작팀 역할 대신 처리 시점의 멤버십으로 프로젝트 접근 범위를 결정합니다. */
export function resolveProjectAccess(project: ProjectDetail, userId: number) {
    const member = findActiveWorkspaceMemberByUserId(project.workspaceId, userId);
    if (!member) return null;

    const participant = project.members.find(item =>
        item.active && item.workspaceMemberId === member.workspaceMemberId
    );
    const isManager = member.workspaceRole === 'OWNER' || member.workspaceRole === 'ADMIN';
    if (!isManager && !participant) return null;

    const isOwner = project.ownerWorkspaceMemberId === member.workspaceMemberId;
    return {
        workspaceMemberId: member.workspaceMemberId,
        workspaceRole: member.workspaceRole,
        isManager,
        canManageProject: isManager || isOwner,
        canEdit: isManager || isOwner || participant?.permission === 'EDIT'
    };
}
