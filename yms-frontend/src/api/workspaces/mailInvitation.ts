import type { WorkspaceInvitation } from '../../types/workspace';
import { requestApi } from '../client';

/** 초대 메일의 ID와 일치하는 본인의 대기 초대만 조회한다. */
export async function getMailInvitation(id: string) {
    const { data } = await requestApi<WorkspaceInvitation[]>({
        url: '/workspace-invitations', params: { status: 'PENDING' }
    });
    // 서버가 만료 여부를 판정하므로 기기 시각으로 다시 거르지 않는다.
    return data.find(item => String(item.invitationId) === id);
}
