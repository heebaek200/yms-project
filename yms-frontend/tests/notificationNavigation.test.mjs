import assert from 'node:assert/strict';
import { after, test } from 'node:test';
import { createServer } from 'vite';

const vite = await createServer({ configFile: false, server: { middlewareMode: true, ws: false }, appType: 'custom' });
after(() => vite.close());

const { findNotificationForRetry, selectNotification } = await vite.ssrLoadModule('/src/navigation/selectNotification.ts');
const {
    beginNotificationSelection,
    cancelNotificationSelection,
    createNotificationSelectionOwner,
    finishNotificationSelection,
    getNotificationSelectionSnapshot,
    reportNotificationSelection,
    subscribeNotificationSelection
} = await vite.ssrLoadModule('/src/navigation/notificationSelectionStore.ts');
const {
    getNotificationHistoryDestination,
    isNotificationPushPending,
    markNotificationNavigationSource,
    readProjectWorkspaceSwitchQuery,
    rememberNotificationHistoryWorkspace,
    replaceNotificationHistoryWorkspace
} = await vite.ssrLoadModule('/src/navigation/notificationNavigationHistory.ts');
const { resolveNotificationDestination: resolveTarget } = await vite.ssrLoadModule('/src/api/notifications/notificationTargets.ts');
const notifications = await vite.ssrLoadModule('/src/api/notifications/notifications.ts');
const { getPendingWorkspaceInvitations, isWorkspaceInvitationExpired } = await vite.ssrLoadModule('/src/api/workspaces/invitations.ts');
const { addMockWorkspaceInvitation } = await vite.ssrLoadModule('/src/api/workspaces/workspaceInvitationStore.ts');
const { readSettlement, saveSettlement } = await vite.ssrLoadModule('/src/api/settlements/settlementStore.ts');
const { login } = await vite.ssrLoadModule('/tests/sessionFixture.mjs');
const { saveStoredAuth } = await vite.ssrLoadModule('/tests/sessionFixture.mjs');

// 기존 시나리오의 저장소는 테스트에서만 주입하고 실제 이동·권한 판정 로직을 검증한다.
const { findActiveWorkspaceMemberByUserId } = await vite.ssrLoadModule('/src/api/workspaces/members.ts');
const { getWorkspaceInvitations } = await vite.ssrLoadModule('/src/api/workspaces/invitations.ts');
const { createMockChatAdapter } = await vite.ssrLoadModule('/src/api/chat/mockChatAdapter.ts');
const { getWorkspaceProject } = await vite.ssrLoadModule('/src/api/projects/projects.ts');
const { getProjectTask } = await vite.ssrLoadModule('/src/api/projects/projectTasks.ts');
const { getWorkspaceSettlement } = await vite.ssrLoadModule('/src/api/settlements/settlements.ts');
const { getMySettlement } = await vite.ssrLoadModule('/src/api/settlements/mySettlements.ts');

function resolveNotificationDestination(item, user) {
    return resolveTarget(item, user, {
        role: id => findActiveWorkspaceMemberByUserId(id, user.userId)?.workspaceRole,
        invitations: async () => data(await getWorkspaceInvitations(user.email, { status: 'ALL' })),
        getChatRoom: (workspaceId, project) => createMockChatAdapter({ workspaceId, userId: user.userId }).getRoom(project),
        getWorkspaceProject, getProjectTask, getWorkspaceSettlement, getMySettlement
    });
}

function data(response) {
    assert.equal(response.success, true, response.message);
    return response.data;
}

function useSessionStorage(t) {
    for (const key of ['localStorage', 'sessionStorage']) {
        const values = new Map();
        const original = Object.getOwnPropertyDescriptor(globalThis, key);
        Object.defineProperty(globalThis, key, { configurable: true, value: {
            getItem: id => values.get(id) ?? null,
            setItem: (id, value) => values.set(id, value),
            removeItem: id => values.delete(id)
        } });
        t.after(() => {
            if (original) Object.defineProperty(globalThis, key, original);
            else delete globalThis[key];
        });
    }
}

async function signIn(email = 'test@test.com') {
    const { accessToken, tokenType, ...user } = data(await login({ email, password: '123456' }));
    saveStoredAuth({ user, accessToken, tokenType });
    return user;
}

async function inbox(user) {
    return data(await notifications.getNotifications(user.userId, { unreadOnly: false })).notifications;
}

function ready(path, workspaceId) {
    return { kind: 'ready', path, workspaceId };
}

test('opens the exact task and chat in the target team and supports a project-only alert', async t => {
    useSessionStorage(t);
    const user = await signIn();
    const rows = await inbox(user);
    const task = rows.find(row => row.notificationId === 505);
    const chat = rows.find(row => row.notificationId === 507);
    assert.deepEqual(await resolveNotificationDestination(task, user), ready('/projects/32/tasks?taskId=202', 2));
    assert.deepEqual(await resolveNotificationDestination({ ...task, taskId: null }, user), ready('/projects/32', 2));
    assert.deepEqual(await resolveNotificationDestination(chat, user), ready('/messenger?projectId=32', 2));
    assert.equal((await resolveNotificationDestination({ ...task, projectId: 11 }, user)).kind, 'blocked');
    assert.equal((await resolveNotificationDestination({ ...task, taskId: 99999 }, user)).kind, 'blocked');
    assert.equal((await resolveNotificationDestination({ ...task, projectId: null }, user)).kind, 'read-only');
    assert.equal((await resolveNotificationDestination({ ...chat, workspaceId: 7 }, user)).kind, 'blocked');
});

test('opens a personal invitation without a team switch and distinguishes expired from unavailable invitations', async t => {
    useSessionStorage(t);
    const user = await signIn();
    const invitation = (await inbox(user)).find(row => row.notificationId === 504);
    assert.equal(invitation.workspaceId, null);
    assert.deepEqual(await resolveNotificationDestination(invitation, user), ready('/workspaces?invitationId=41', null));

    const expired = addMockWorkspaceInvitation({
        workspaceId: 7, workspaceName: 'Game Channel Studio', activeProjectCount: 4,
        email: user.email, inviterName: '제작팀 관리자', status: 'PENDING',
        sentAt: '2000-01-01T00:00:00Z', expiresAt: '2000-01-02T00:00:00Z', respondedAt: null
    });
    const pending = data(await getPendingWorkspaceInvitations(user.email));
    assert.ok(!pending.some(item => item.invitationId === expired.invitationId));
    assert.ok(isWorkspaceInvitationExpired({ status: 'PENDING', expiresAt: null }));
    assert.equal((await resolveNotificationDestination({ ...invitation, workspaceInvitationId: expired.invitationId }, user)).kind, 'read-only');
    for (const workspaceInvitationId of [301, 99999]) {
        assert.equal((await resolveNotificationDestination({ ...invitation, workspaceInvitationId }, user)).kind, 'blocked');
    }
});

test('resolves both settlement routes from the target role and reads only the notification ID', async t => {
    useSessionStorage(t);
    const user = await signIn();
    const seed = readSettlement(1, 41);
    const memberSettlement = saveSettlement({
        ...seed, settlementId: undefined, workspaceId: 2, workerMemberId: 202, items: [], totalAmount: '0.00'
    });
    notifications.appendSettlementNotification({
        recipientUserId: user.userId, workspaceId: 2, settlementId: memberSettlement.settlementId,
        senderName: '제작팀 관리자', messageSummary: '정산 상세 이동 검증', timestamp: '2026-12-01T00:00:00Z'
    });
    const alert = (await inbox(user)).find(row => row.messageSummary === '정산 상세 이동 검증');
    assert.notEqual(alert.notificationId, alert.settlementId);
    assert.deepEqual(await resolveNotificationDestination({ ...alert, workspaceId: 1, settlementId: 41 }, user),
        ready('/workspace/settlements?settlementId=41', 1));
    assert.equal((await resolveNotificationDestination({ ...alert, settlementId: 41 }, user)).kind, 'blocked');

    let selected;
    const opened = await selectNotification(alert, {
        resolve: () => resolveNotificationDestination(alert, user),
        isCurrent: () => true,
        confirmDeparture: () => true,
        read: async id => (await notifications.markNotificationAsRead(user.userId, id)).success,
        open: destination => { selected = destination; return true; },
        report: assert.fail
    });
    assert.ok(opened);
    assert.deepEqual(selected, ready(`/my/settlements?settlementId=${alert.settlementId}`, 2));
    assert.ok((await inbox(user)).find(row => row.notificationId === alert.notificationId).read);
});

const unread = { notificationId: 520, read: false };
const chatDestination = ready('/messenger?projectId=32', 2);

function recordSelection(overrides = {}) {
    const actions = [];
    const selection = {
        isCurrent: () => true,
        resolve: async () => { actions.push('check'); return chatDestination; },
        confirmDeparture: () => { actions.push('confirm'); return true; },
        read: async id => { actions.push(id); return true; },
        open: () => { actions.push('open'); return true; },
        report: (_message, retryable) => { actions.push(['notice', retryable]); },
        ...overrides
    };
    return { actions, selection };
}

test('checks access before reading and again before opening', async () => {
    const unreadRun = recordSelection();
    assert.ok(await selectNotification(unread, unreadRun.selection));
    assert.deepEqual(unreadRun.actions, ['check', 'confirm', 520, 'check', 'open']);
    const readRun = recordSelection();
    assert.ok(await selectNotification({ ...unread, read: true }, readRun.selection));
    assert.deepEqual(readRun.actions, ['check', 'confirm', 'check', 'open']);
});

test('reads only an unusable alert and preserves unread status for a blocked or cancelled selection', async () => {
    const unusable = recordSelection({ resolve: async () => ({ kind: 'read-only', message: '대상 없음' }) });
    assert.equal(await selectNotification(unread, unusable.selection), false);
    assert.deepEqual(unusable.actions, [520, ['notice', false]]);
    const blocked = recordSelection({ resolve: async () => ({ kind: 'blocked', message: '접근 확인 불가' }) });
    assert.equal(await selectNotification(unread, blocked.selection), false);
    assert.deepEqual(blocked.actions, [['notice', true]]);
    const cancelled = recordSelection({ confirmDeparture: () => false });
    assert.equal(await selectNotification(unread, cancelled.selection), false);
    assert.deepEqual(cancelled.actions, ['check']);
});

test('suppresses stale read requests and stale navigation before and after an asynchronous read', async () => {
    let current = true;
    const permission = Promise.withResolvers();
    const beforeRead = recordSelection({ isCurrent: () => current, resolve: () => permission.promise });
    const first = selectNotification(unread, beforeRead.selection);
    current = false;
    permission.resolve(chatDestination);
    assert.equal(await first, false);
    assert.deepEqual(beforeRead.actions, []);

    current = true;
    const readStarted = Promise.withResolvers();
    const read = Promise.withResolvers();
    const afterRequest = recordSelection({ isCurrent: () => current, read: () => {
        readStarted.resolve();
        return read.promise;
    } });
    const second = selectNotification(unread, afterRequest.selection);
    await readStarted.promise;
    current = false;
    read.resolve(true);
    assert.equal(await second, false);
    assert.deepEqual(afterRequest.actions, ['check', 'confirm']);
});

test('permits retry after read failure and keeps a successful read if final access fails', async () => {
    const failed = recordSelection({ read: async () => false });
    assert.equal(await selectNotification(unread, failed.selection), false);
    assert.deepEqual(failed.actions, ['check', 'confirm', ['notice', true]]);

    let checks = 0;
    let currentNotification = unread;
    let retryNotificationId;
    const failedAfterRead = recordSelection({
        resolve: async () => {
            checks += 1;
            return checks === 1 ? chatDestination : { kind: 'blocked', message: '접근 확인 불가' };
        },
        read: async () => {
            currentNotification = { ...unread, read: true };
            return true;
        },
        report: (_message, retryable) => {
            if (retryable) retryNotificationId = unread.notificationId;
        }
    });
    assert.equal(await selectNotification(unread, failedAfterRead.selection), false);
    assert.deepEqual(failedAfterRead.actions, ['confirm']);
    assert.deepEqual([currentNotification].filter(item => !item.read), []);
    const retryNotification = findNotificationForRetry([currentNotification], retryNotificationId);
    assert.equal(retryNotification, currentNotification);
    const retryRun = recordSelection();
    assert.ok(await selectNotification(retryNotification, retryRun.selection));
    assert.deepEqual(retryRun.actions, ['check', 'confirm', 'check', 'open']);
});

test('shares pending rows across both entry points without cancelling the other entry owner', t => {
    const dashboard = createNotificationSelectionOwner();
    const drawer = createNotificationSelectionOwner();
    const dashboardSnapshots = [];
    const drawerSnapshots = [];
    t.after(subscribeNotificationSelection(() => dashboardSnapshots.push(getNotificationSelectionSnapshot())));
    t.after(subscribeNotificationSelection(() => drawerSnapshots.push(getNotificationSelectionSnapshot())));
    t.after(() => {
        cancelNotificationSelection(dashboard);
        cancelNotificationSelection(drawer);
    });
    const first = beginNotificationSelection(dashboard, 501);
    assert.equal(dashboardSnapshots.at(-1), drawerSnapshots.at(-1));
    assert.equal(getNotificationSelectionSnapshot().pendingNotificationId, 501);
    assert.equal(getNotificationSelectionSnapshot().owner, dashboard);
    assert.equal(beginNotificationSelection(drawer, 501), null);
    cancelNotificationSelection(drawer);
    assert.equal(getNotificationSelectionSnapshot().pendingNotificationId, 501);

    reportNotificationSelection(first, '최종 대상 확인 실패', true);
    finishNotificationSelection(first);
    assert.equal(getNotificationSelectionSnapshot().owner, dashboard);
    assert.equal(getNotificationSelectionSnapshot().feedback.retryNotificationId, 501);

    const retry = beginNotificationSelection(drawer, 501);
    cancelNotificationSelection(dashboard);
    reportNotificationSelection(first, '이전 알림 오류', true);
    finishNotificationSelection(first);
    assert.equal(getNotificationSelectionSnapshot().pendingNotificationId, 501);
    assert.equal(getNotificationSelectionSnapshot().owner, drawer);
    const latest = beginNotificationSelection(dashboard, 505);
    cancelNotificationSelection(drawer);
    reportNotificationSelection(retry, '이전 재시도 오류', true);
    finishNotificationSelection(retry);
    assert.equal(getNotificationSelectionSnapshot().pendingNotificationId, 505);
    assert.equal(getNotificationSelectionSnapshot().owner, dashboard);
    reportNotificationSelection(latest, '새 알림 일시 실패', true);
    finishNotificationSelection(latest);
    assert.equal(dashboardSnapshots.at(-1), drawerSnapshots.at(-1));
    assert.equal(getNotificationSelectionSnapshot().pendingNotificationId, null);
    assert.equal(getNotificationSelectionSnapshot().owner, dashboard);
    assert.equal(getNotificationSelectionSnapshot().feedback.retryNotificationId, 505);
});

test('제작팀 전환 시 채널·프로젝트 그룹·페이지를 단독으로 선택한 경우에도 모두 지운다', () => {
    for (const search of ['channelId=1', 'projectGroupId=2', 'page=3', 'channelId=1&projectGroupId=2&page=3']) {
        const params = new URLSearchParams(search);
        assert.equal(readProjectWorkspaceSwitchQuery(params).toString(), '');
        assert.equal(params.toString(), search);
    }
});

test('직접 전환과 이전 제작팀 이력 복귀 시 프로젝트의 공통 필터만 같은 순서로 유지한다', () => {
    const params = new URLSearchParams({
        view: 'archived', channelId: '1', keyword: '샘플 + 영상', page: '3',
        status: 'EDITING', projectGroupId: '2', participation: 'MINE', create: 'true'
    });
    const expected = new URLSearchParams({
        view: 'archived', keyword: '샘플 + 영상', status: 'EDITING', participation: 'MINE'
    }).toString();
    assert.equal(readProjectWorkspaceSwitchQuery(params).toString(), expected);
    assert.deepEqual(getNotificationHistoryDestination('/projects', `?${params}`),
        { pathname: '/projects', search: expected });
    assert.deepEqual(getNotificationHistoryDestination('/projects/12', `?${params}`),
        { pathname: '/projects', search: '' });
});

test('normalizes old team history without carrying over team-specific filters or detail IDs', () => {
    assert.deepEqual(getNotificationHistoryDestination('/projects/12/tasks', '?taskId=111'),
        { pathname: '/projects', search: '' });
    assert.deepEqual(
        getNotificationHistoryDestination('/projects', '?keyword=review&status=REVIEW&channelId=1&projectGroupId=2&page=3'),
        { pathname: '/projects', search: 'keyword=review&status=REVIEW' }
    );
    assert.deepEqual(
        getNotificationHistoryDestination('/workspace/settlements', '?status=PAID&periodStart=2026-10-01&workerMemberId=104&settlementId=41&page=2'),
        { pathname: '/workspace/settlements', search: 'status=PAID&periodStart=2026-10-01' }
    );
    assert.deepEqual(getNotificationHistoryDestination('/messenger', '?projectId=11'),
        { pathname: '/messenger', search: '' });
    assert.deepEqual(getNotificationHistoryDestination('/workspace/settings', '?tab=channels'),
        { pathname: '/workspace/settings', search: 'tab=channels' });
});

test('records earlier workspace entries and releases only the latest cross-team push guard', t => {
    const history = {
        state: { key: 'source', idx: 3, usr: { filter: 'keep' } },
        replaceState(state) { this.state = state; }
    };
    const original = Object.getOwnPropertyDescriptor(globalThis, 'window');
    Object.defineProperty(globalThis, 'window', { configurable: true, value: { history } });
    t.after(() => {
        if (original) Object.defineProperty(globalThis, 'window', original);
        else delete globalThis.window;
    });
    rememberNotificationHistoryWorkspace(1);
    rememberNotificationHistoryWorkspace(2);
    assert.deepEqual(history.state, {
        key: 'source', idx: 3, usr: { filter: 'keep', notificationWorkspaceId: 1 }
    });

    const olderPush = markNotificationNavigationSource(1);
    const latestPush = markNotificationNavigationSource(2);
    olderPush();
    assert.ok(isNotificationPushPending());
    latestPush();
    assert.equal(isNotificationPushPending(), false);
    assert.equal(history.state.usr.notificationWorkspaceId, 2);
});

test('reassigns a safe same-URL history entry while preserving Router key, URL, and scroll state', t => {
    const history = {
        state: {
            key: 'restored',
            idx: 4,
            scroll: { x: 10, y: 240 },
            usr: {
                filter: 'keep',
                focusFromNotification: true,
                notificationWorkspaceId: 1
            }
        },
        replaceState(state, title, url) {
            this.state = state;
            this.title = title;
            this.url = url;
        }
    };
    const original = Object.getOwnPropertyDescriptor(globalThis, 'window');
    Object.defineProperty(globalThis, 'window', { configurable: true, value: { history } });
    t.after(() => {
        if (original) Object.defineProperty(globalThis, 'window', original);
        else delete globalThis.window;
    });

    replaceNotificationHistoryWorkspace(2);

    assert.deepEqual(history.state, {
        key: 'restored',
        idx: 4,
        scroll: { x: 10, y: 240 },
        usr: { filter: 'keep', notificationWorkspaceId: 2 }
    });
    assert.equal(history.title, '');
    assert.equal(history.url, undefined);
});
