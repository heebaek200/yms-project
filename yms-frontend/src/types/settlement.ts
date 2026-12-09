export type SettlementStatus = 'DRAFT' | 'CONFIRMED' | 'PAID';
export type SettlementMemberStatus = 'ACTIVE' | 'LEFT' | 'REMOVED';
export type SettlementPeriod = { periodStart: string; periodEnd: string };
export type SettlementItem = {
    settlementItemId: number;
    taskId: number;
    projectId: number;
    projectTitle: string;
    projectDeleted: boolean;
    taskTypeName: string;
    completedAt: string;
    amountSnapshot: string;
};
export type SettlementHeader = SettlementPeriod & {
    settlementId: number;
    workerMemberId: number;
    workerName: string;
    memberStatus: SettlementMemberStatus;
    status: SettlementStatus;
    totalAmount: string;
    version: number;
    createdByName: string;
    createdAt: string;
    confirmedByName: string | null;
    confirmedAt: string | null;
    paidByName: string | null;
    paidAt: string | null;
};
export type SettlementSummary = SettlementHeader & { taskCount: number };
export type SettlementDetail = SettlementHeader & { settlementItems: SettlementItem[] };
export type SettlementCandidate = Pick<SettlementHeader, 'workerMemberId' | 'workerName' | 'memberStatus' | 'totalAmount'> & { taskCount: number };
export type SettlementListQuery = Partial<SettlementPeriod> & {
    workerMemberId?: number;
    status?: SettlementStatus;
    page?: number;
    size?: number;
};
export type SettlementDraftRequest = SettlementPeriod & { workerMemberId: number };
export type SettlementVersionRequest = { expectedVersion: number };
export type SettlementRecalculation = {
    settlement: SettlementDetail;
    addedItems: SettlementItem[];
    removedItems: SettlementItem[];
    amountChanges: { taskId: number; previousAmount: string; currentAmount: string }[];
    previousTotalAmount: string;
};
