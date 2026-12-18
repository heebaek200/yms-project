import assert from 'node:assert/strict';
import { after, test } from 'node:test';
import { createServer } from 'vite';

const vite = await createServer({ configFile: false, server: { middlewareMode: true, ws: false }, appType: 'custom' });
after(() => vite.close());

const api = await vite.ssrLoadModule('/src/api/settlements/settlements.ts');
const store = await vite.ssrLoadModule('/src/api/settlements/settlementStore.ts');
const tasks = await vite.ssrLoadModule('/src/api/projects/projectTaskStore.ts');
const projects = await vite.ssrLoadModule('/src/api/projects/projectStore.ts');
const { deleteProjectTask } = await vite.ssrLoadModule('/src/api/projects/projectTasks.ts');
const { getNotifications } = await vite.ssrLoadModule('/src/api/notifications/notifications.ts');
const owner = 24601;
const admin = 24603;
const member = 24604;
const workspace = 1;

function data(response) {
    assert.equal(response.success, true, response.message);
    return response.data;
}

const period = (periodStart, periodEnd = periodStart) => ({ periodStart, periodEnd });
const requestVersion = row => ({ expectedVersion: row.version });
const list = query => api.listWorkspaceSettlements(workspace, owner, query);
const candidates = (dates, caller = owner) => api.listSettlementCandidates(workspace, caller, dates);
const create = (dates, workerMemberId = 104) => api.createWorkspaceSettlement(workspace, owner, { ...dates, workerMemberId });
const get = row => api.getWorkspaceSettlement(workspace, owner, row.settlementId);
const recalculate = row => api.recalculateWorkspaceSettlement(workspace, admin, row.settlementId, requestVersion(row));
const confirm = row => api.confirmWorkspaceSettlement(workspace, owner, row.settlementId, requestVersion(row));
const discard = row => api.deleteWorkspaceSettlementDraft(workspace, admin, row.settlementId, requestVersion(row));
const markPaid = row => api.markWorkspaceSettlementPaid(workspace, owner, row.settlementId, requestVersion(row));

function addTask(props) {
    const { taskId: _seedId, ...seed } = tasks.readStoredProjectTask(workspace, 11, 101);
    return tasks.insertStoredProjectTask({ ...seed, workerAmount: '12.34', ...props });
}

test('guards all administration at the workspace boundary and keeps the existing confirmed seed locked', async () => {
    const row = data(await api.getWorkspaceSettlement(workspace, admin, 41));
    assert.equal(row.settlementItems[0].taskId, 111);
    assert.equal(store.isTaskSettled(workspace, 111), true);
    const v = requestVersion(row);
    const results = await Promise.all([
        api.listWorkspaceSettlements(workspace, member, {}),
        candidates(period('2026-10-02'), member),
        api.getWorkspaceSettlement(workspace, member, 41),
        api.createWorkspaceSettlement(workspace, member, { ...period('2026-10-02'), workerMemberId: 104 }),
        api.recalculateWorkspaceSettlement(workspace, member, 41, v),
        api.deleteWorkspaceSettlementDraft(workspace, member, 41, v),
        api.confirmWorkspaceSettlement(workspace, member, 41, v),
        api.markWorkspaceSettlementPaid(workspace, member, 41, v)
    ]);
    assert.ok(results.every(result => result.errorCode === 'FORBIDDEN'));
    assert.equal((await api.getWorkspaceSettlement(2, 24621, 41)).errorCode, 'SETTLEMENT_NOT_FOUND');
});

test('validates dates and filters same-day completions in Seoul time with overlap for lists', async () => {
    const before = addTask({ completedAt: '2027-02-01T14:59:59Z' });
    const after = addTask({ completedAt: '2027-02-01T15:00:00Z' });
    addTask({ completedAt: '2027-02-01T15:45:00Z', workerAmount: '0.00' });
    addTask({ completedAt: '2027-02-01T16:00:00Z', deletedAt: '2027-02-02T00:00:00Z' });
    assert.equal((await candidates(period('2027-02-29'))).errorCode, 'INVALID_SETTLEMENT_PERIOD');
    assert.equal((await list(period('2027-02-03', '2027-02-02'))).errorCode, 'INVALID_SETTLEMENT_PERIOD');
    assert.equal((await create(period('2027-02-03'))).errorCode, 'SETTLEMENT_NO_PAYABLE_TASKS');
    const first = data(await create(period('2027-02-01')));
    const overlapping = data(await create(period('2027-02-01', '2027-02-02')));
    assert.deepEqual(first.settlementItems.map(item => item.taskId), [before.taskId]);
    assert.deepEqual(overlapping.settlementItems.map(item => item.taskId), [after.taskId]);
    const listed = data(await list({ periodStart: '2027-02-02', workerMemberId: 104, status: 'DRAFT', size: 1 }));
    assert.equal(listed.totalCount, 1);
    assert.equal(listed.items[0].settlementId, overlapping.settlementId);
    assert.equal((await create(period('2027-02-01', '2027-02-02'))).errorCode, 'SETTLEMENT_NO_PAYABLE_TASKS');
    data(await discard(first));
    const replacement = data(await create(period('2027-02-01')));
    assert.equal(replacement.settlementItems[0].taskId, before.taskId);
});

test('rechecks the whole candidate set and distinguishes stale versions from changes in the work', async () => {
    const initial = addTask({ completedAt: '2027-03-01T10:00:00Z' });
    const removed = addTask({ completedAt: '2027-03-01T11:00:00Z' });
    const draft = data(await create(period('2027-03-01')));
    const added = addTask({ completedAt: '2027-03-01T12:00:00Z' });
    tasks.replaceStoredProjectTask({ ...initial, workerAmount: '14.50' });
    tasks.replaceStoredProjectTask({ ...removed, status: 'REVIEW', completedAt: null });
    assert.equal((await confirm(draft)).errorCode, 'SETTLEMENT_RECALCULATION_REQUIRED');
    assert.deepEqual(data(await get(draft)), draft);
    const recalculated = data(await recalculate(draft));
    assert.equal(recalculated.previousTotalAmount, '24.68');
    assert.equal(recalculated.settlement.totalAmount, '26.84');
    assert.deepEqual(recalculated.addedItems.map(item => item.taskId), [added.taskId]);
    assert.deepEqual(recalculated.removedItems.map(item => item.taskId), [removed.taskId]);
    assert.deepEqual(recalculated.amountChanges, [{ taskId: initial.taskId, previousAmount: '12.34', currentAmount: '14.50' }]);
    assert.equal((await confirm(draft)).errorCode, 'SETTLEMENT_VERSION_CONFLICT');
    assert.equal((await recalculate(draft)).errorCode, 'SETTLEMENT_VERSION_CONFLICT');
    assert.equal((await discard(draft)).errorCode, 'SETTLEMENT_VERSION_CONFLICT');
    assert.equal((await api.recalculateWorkspaceSettlement(workspace, owner, draft.settlementId, {})).errorCode, 'INVALID_INPUT_VALUE');

    const beforeConfirmation = recalculated.settlement;
    const reviewed = data(await confirm(beforeConfirmation));
    assert.equal(reviewed.status, 'CONFIRMED');
    assert.equal(reviewed.totalAmount, '26.84');
    assert.equal(store.isTaskSettled(workspace, initial.taskId), true);
    assert.equal((await deleteProjectTask(workspace, 11, initial.taskId, { expectedVersion: initial.version },
        { userId: owner, userName: '테스트 사용자', workspaceRole: 'OWNER' })).errorCode, 'TASK_ALREADY_SETTLED');
    assert.equal((await markPaid(beforeConfirmation)).errorCode, 'SETTLEMENT_VERSION_CONFLICT');
    const paid = data(await markPaid(reviewed));
    assert.equal(paid.status, 'PAID');
    assert.deepEqual(paid.settlementItems, reviewed.settlementItems);
    assert.equal(store.isTaskSettled(workspace, added.taskId), true);
    assert.equal((await discard(paid)).errorCode, 'SETTLEMENT_NOT_DRAFT');
    const inbox = data(await getNotifications(member, { workspaceId: workspace, limit: 20 }));
    assert.equal(inbox.notifications.filter(item => item.settlementId === paid.settlementId && item.notificationType === 'SETTLEMENT_UPDATE').length, 2);
});

test('releases a competing draft reservation, rejects a duplicate write atomically, and keeps empty drafts deletable', async () => {
    const firstTask = addTask({ completedAt: '2027-04-01T10:00:00Z' });
    const first = data(await create(period('2027-04-01')));
    const secondTask = addTask({ completedAt: '2027-04-02T10:00:00Z' });
    const second = data(await create(period('2027-04-01', '2027-04-02')));
    const firstRecord = store.readSettlement(workspace, first.settlementId);
    const secondRecord = store.readSettlement(workspace, second.settlementId);
    assert.equal(store.saveSettlement({ ...secondRecord, items: [...secondRecord.items, ...firstRecord.items], totalAmount: '24.68', version: 2 }), null);
    assert.deepEqual(data(await get(second)), second);
    data(await discard(first));
    assert.equal((await confirm(second)).errorCode, 'SETTLEMENT_RECALCULATION_REQUIRED');
    for (const task of [firstTask, secondTask]) tasks.replaceStoredProjectTask({ ...task, deletedAt: '2027-04-03T10:00:00Z' });
    const empty = data(await recalculate(second)).settlement;
    assert.equal(empty.totalAmount, '0.00');
    assert.equal((await confirm(empty)).errorCode, 'SETTLEMENT_NO_PAYABLE_TASKS');
    data(await discard(empty));
});

test('serializes competing creates and preserves the prior draft when a recalculated total exceeds storage precision', async () => {
    const dates = period('2027-06-01');
    const completedAt = '2027-06-01T10:00:00Z';
    const task = addTask({ completedAt, workerAmount: '9999999999999.99' });
    const requests = await Promise.all([create(dates), create(dates)]);
    const winner = data(requests.find(result => result.success));
    assert.equal(requests.filter(result => result.success).length, 1);
    assert.equal(requests.find(result => !result.success).errorCode, 'SETTLEMENT_NO_PAYABLE_TASKS');
    assert.deepEqual(winner.settlementItems.map(item => item.taskId), [task.taskId]);
    addTask({ completedAt, workerAmount: '0.01' });
    assert.equal((await recalculate(winner)).errorCode, 'INVALID_INPUT_VALUE');
    assert.deepEqual(data(await get(winner)), winner);
});

test('includes completed work from departed workers and cancelled or deleted projects with stable historical titles', async () => {
    const project = projects.readProject(workspace, 14);
    projects.replaceProject({ ...project, status: 'CANCELLED' });
    const date = period('2027-05-01');
    addTask({ projectId: 14, assigneeWorkspaceMemberId: 105, completedAt: '2027-05-01T10:00:00Z' });
    addTask({ projectId: 14, assigneeWorkspaceMemberId: 106, completedAt: '2027-05-01T11:00:00Z' });
    const workers = data(await candidates(date));
    assert.equal(workers.find(worker => worker.workerMemberId === 105).memberStatus, 'LEFT');
    assert.equal(workers.find(worker => worker.workerMemberId === 106).memberStatus, 'REMOVED');
    const draft = data(await create(date, 105));
    const confirmed = data(await confirm(draft));
    projects.replaceProject({ ...project, title: '변경 후 프로젝트명' });
    projects.removeProject(14);
    const draftFromDeleted = data(await create(date, 106));
    const historicalItem = data(await get(confirmed)).settlementItems[0];
    assert.equal(historicalItem.projectDeleted, true);
    assert.equal(historicalItem.projectTitle, project.title);
    assert.equal(draftFromDeleted.settlementItems[0].projectDeleted, true);
    assert.equal(draftFromDeleted.settlementItems[0].projectTitle, '변경 후 프로젝트명');
});

test('personal settlement reads derive the recipient from the session before paging or looking up details', async t => {
    const { listMySettlements, getMySettlement } = await vite.ssrLoadModule('/src/api/settlements/mySettlements.ts');
    const { saveStoredAuth, clearStoredAuth } = await vite.ssrLoadModule('/tests/sessionFixture.mjs');
    const { login } = await vite.ssrLoadModule('/tests/sessionFixture.mjs');
    for (const key of ['localStorage', 'sessionStorage']) {
        const values = new Map();
        const original = Object.getOwnPropertyDescriptor(globalThis, key);
        Object.defineProperty(globalThis, key, { configurable: true, value: {
            getItem: k => values.get(k) ?? null, setItem: (k, v) => values.set(k, v), removeItem: k => values.delete(k)
        } });
        t.after(() => { if (original) Object.defineProperty(globalThis, key, original); else delete globalThis[key]; });
    }
    async function signIn(email) {
        const { accessToken, tokenType, ...user } = data(await login({ email, password: '123456' }));
        saveStoredAuth({ accessToken, tokenType, user });
    }
    const dates = period('2031-01-01');
    const seed = store.readSettlement(1, 41);
    const draft = { ...seed, ...dates, settlementId: undefined, items: [], totalAmount: '0.00', status: 'DRAFT' };
    const first = store.saveSettlement(draft);
    const second = store.saveSettlement(draft);
    const other = store.saveSettlement({ ...draft, workerMemberId: 101 });
    const outside = store.saveSettlement({ ...draft, workspaceId: 2, workerMemberId: 201 });
    assert.equal((await listMySettlements(1, {})).errorCode, 'UNAUTHORIZED');
    await signIn('editor@yms.test');
    const rows = data(await listMySettlements(1, { ...dates, workerMemberId: 101, size: 1 }));
    assert.deepEqual([rows.totalCount, rows.items[0].settlementId], [2, second.settlementId]);
    assert.deepEqual(Object.keys(rows.items[0]).sort(), ['periodEnd','periodStart','settlementId','status','taskCount','totalAmount'].sort());
    assert.equal(data(await listMySettlements(1, { ...dates, size: 1, page: 99 })).items[0].settlementId, first.settlementId);
    assert.equal(data(await listMySettlements(1, { ...dates, status: 'PAID', page: 99 })).page, 1);
    const detail = data(await getMySettlement(1, 41));
    assert.equal(detail.settlementItems[0].taskId, 111);
    assert.equal(Object.hasOwn(detail, 'workerName'), false);
    for (const id of [other.settlementId, outside.settlementId, 999999]) {
        assert.equal((await getMySettlement(1, id)).errorCode, 'SETTLEMENT_NOT_FOUND');
    }
    const pending = getMySettlement(1, 41);
    clearStoredAuth();
    assert.equal((await pending).errorCode, 'UNAUTHORIZED');
    await signIn('test@test.com');
    assert.equal((await getMySettlement(1, 41)).errorCode, 'FORBIDDEN');
    assert.equal((await listMySettlements(1, {})).errorCode, 'FORBIDDEN');
});

test('an unread settlement notification remains actionable alongside a read error', async () => {
    const { createElement } = await import('react');
    const { renderToStaticMarkup } = await import('react-dom/server');
    const { default: NotificationList } = await vite.ssrLoadModule('/src/components/common/NotificationList.tsx');
    const notifications = await vite.ssrLoadModule('/src/api/notifications/notifications.ts');
    notifications.appendSettlementNotification({
        recipientUserId: member, workspaceId: workspace, settlementId: 41, senderName: '관리자',
        messageSummary: '정산 읽음 재시도', timestamp: '2026-12-01T00:00:00Z'
    });
    const loadUnread = async () => data(await notifications.getNotifications(member, { unreadOnly: true })).notifications;
    const item = (await loadUnread()).find(row => row.messageSummary === '정산 읽음 재시도');
    notifications.setNotificationsMockScenario('SERVER_ERROR');
    let failed;
    try {
        failed = await notifications.markNotificationAsRead(member, item.notificationId);
    } finally {
        notifications.setNotificationsMockScenario('SUCCESS');
    }
    assert.equal(failed.success, false);
    assert.ok((await loadUnread()).some(row => row.notificationId === item.notificationId));
    const render = items => renderToStaticMarkup(createElement(NotificationList, {
        notifications: items, errorMessage: failed.message, onNotificationSelect() {}
    }));
    assert.match(render([item]), /role="alert"/);
    assert.match(render([item]), /<button[^>]*aria-label="정산 변경: 정산 읽음 재시도"/);
    assert.doesNotMatch(render([]), /<button|표시할 알림이 없습니다/);
    data(await notifications.markNotificationAsRead(member, item.notificationId));
    assert.ok(!(await loadUnread()).some(row => row.notificationId === item.notificationId));
});
