import type * as Admin from '../settlements/settlements';
import type * as Personal from '../settlements/mySettlements';
import { send, workspace } from './request';

export type { MySettlementDetail, MySettlementPageData } from '../settlements/mySettlements';

const list = (id: number) => workspace(id) + '/settlements';
const item = (id: number, settlement: number) => list(id) + '/' + settlement;

/** 관리자 조회와 변경은 같은 제작팀의 정산 경로를 사용하며 변경을 자동 재시도하지 않는다. */
export const listWorkspaceSettlements: typeof Admin.listWorkspaceSettlements = (id, _user, query) =>
    send(list(id), 'GET', undefined, query);
export const listSettlementCandidates: typeof Admin.listSettlementCandidates = (id, _user, query) =>
    send(workspace(id) + '/settlement-candidates', 'GET', undefined, query);
export const getWorkspaceSettlement: typeof Admin.getWorkspaceSettlement = (id, _user, settlement) =>
    send(item(id, settlement));
export const createWorkspaceSettlement: typeof Admin.createWorkspaceSettlement = (id, _user, body) =>
    send(list(id), 'POST', body);
export const recalculateWorkspaceSettlement: typeof Admin.recalculateWorkspaceSettlement = (id, _user, settlement, body) =>
    send(item(id, settlement) + '/recalculate', 'POST', body);
export const deleteWorkspaceSettlementDraft: typeof Admin.deleteWorkspaceSettlementDraft = (id, _user, settlement, body) =>
    send(item(id, settlement), 'DELETE', body);
export const confirmWorkspaceSettlement: typeof Admin.confirmWorkspaceSettlement = (id, _user, settlement, body) =>
    send(item(id, settlement) + '/confirm', 'POST', body);
export const markWorkspaceSettlementPaid: typeof Admin.markWorkspaceSettlementPaid = (id, _user, settlement, body) =>
    send(item(id, settlement) + '/mark-paid', 'POST', body);

/** 개인 조회는 로그인 계정에 귀속되며 목록과 상세에 제작팀을 명시한다. */
export const listMySettlements: typeof Personal.listMySettlements = (workspaceId, query) =>
    send('/users/me/settlements', 'GET', undefined, { ...query, workspaceId });
export const getMySettlement: typeof Personal.getMySettlement = (workspaceId, settlement) =>
    send('/users/me/settlements/' + settlement, 'GET', undefined, { workspaceId });
