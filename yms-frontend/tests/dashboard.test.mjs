import assert from 'node:assert/strict';
import { after, test } from 'node:test';
import { createServer } from 'vite';

const vite = await createServer({
    configFile: false,
    server: { middlewareMode: true, ws: false },
    appType: 'custom'
});
after(() => vite.close());

const operations = await vite.ssrLoadModule('/src/api/dashboard/operations.ts');
const projectApi = await vite.ssrLoadModule('/src/api/projects/projects.ts');
const projectStore = await vite.ssrLoadModule('/src/api/projects/projectStore.ts');
const taskApi = await vite.ssrLoadModule('/src/api/projects/projectTasks.ts');
const taskStore = await vite.ssrLoadModule('/src/api/projects/projectTaskStore.ts');
const workspaceApi = await vite.ssrLoadModule('/src/api/workspaces/workspaces.ts');

const workspaceId = 1;
const ownerUserId = 24601;
const ownerContext = {
    userId: ownerUserId,
    userName: '테스트 사용자',
    workspaceRole: 'OWNER'
};

function data(response) {
    assert.equal(response.success, true, response.message);
    return response.data;
}

function projectProgress(result, projectId) {
    const row = result.projectProgress.find(item => item.projectId === projectId);
    assert.ok(row, `projectProgress에 Project ${projectId}가 있어야 합니다.`);
    return row;
}

function workerLoad(result, workspaceMemberId) {
    const row = result.workerLoad.find(item => (
        item.workspaceMemberId === workspaceMemberId
    ));
    assert.ok(row, `workerLoad에 멤버 ${workspaceMemberId}가 있어야 합니다.`);
    return row;
}

const read = (targetWorkspaceId = workspaceId, userId = ownerUserId) => (
    operations.getDashboardOperations(targetWorkspaceId, userId)
);

test('aggregates the current workspace snapshot in the REST 6.1.1 order', async () => {
    const result = data(await read());

    assert.deepEqual(result.statusDistribution, [
        { status: 'PLANNING', count: 2 },
        { status: 'EDITING', count: 1 },
        { status: 'REVIEW', count: 1 },
        { status: 'UPLOADED', count: 0 },
        { status: 'CANCELLED', count: 0 }
    ]);
    assert.deepEqual(
        result.projectProgress.map(project => project.projectId),
        [14, 11, 13, 15],
        '보관 Project #12는 빠지고 수정 시각·ID 내림차순이어야 합니다.'
    );
    assert.deepEqual(projectProgress(result, 11), {
        projectId: 11,
        title: '카메라 롱폼 리뷰',
        status: 'REVIEW',
        completedTaskCount: 3,
        totalTaskCount: 4,
        progressPercent: 75
    });
    assert.equal(projectProgress(result, 13).progressPercent, 0);
    assert.deepEqual(result.workerLoad, [
        {
            workspaceMemberId: 102,
            name: '윤공동',
            assignedTaskCount: 21,
            inProgressTaskCount: 0
        },
        {
            workspaceMemberId: 104,
            name: '이편집',
            assignedTaskCount: 2,
            inProgressTaskCount: 0
        },
        {
            workspaceMemberId: 101,
            name: '테스트 사용자',
            assignedTaskCount: 1,
            inProgressTaskCount: 0
        }
    ]);
});

test('distinguishes a Project with no tasks from a zero-percent Project', async () => {
    const created = data(await projectApi.createWorkspaceProject(workspaceId, {
        title: '운영 현황 작업 없음',
        content: null,
        channelId: 1,
        projectGroupId: null,
        videoType: 'LONG',
        status: 'PLANNING',
        dueDate: null,
        plannedUploadDate: null
    }, ownerContext));
    const result = data(await read());

    assert.equal(result.projectProgress[0].projectId, created.projectId);
    assert.deepEqual(projectProgress(result, created.projectId), {
        projectId: created.projectId,
        title: created.title,
        status: 'PLANNING',
        completedTaskCount: 0,
        totalTaskCount: 0,
        progressPercent: null
    });
    assert.equal(projectProgress(result, 13).progressPercent, 0);
});

test('rounds Project progress with the backend HALF_UP rule', async () => {
    const inserted = Array.from({ length: 139 }, (_, index) => (
        taskStore.insertStoredProjectTask({
            workspaceId,
            projectId: 13,
            taskTypeId: 1,
            content: `반올림 회귀 ${index + 1}`,
            assigneeProjectMemberId: projectStore.getProjectMemberId(13, 102),
            assigneeWorkspaceMemberId: 102,
            startDate: null,
            endDate: null,
            workerAmount: '0.00',
            status: index < 23 ? 'COMPLETED' : 'WAITING',
            completedAt: index < 23
                ? '2026-10-20T10:00:00+09:00'
                : null,
            version: 1,
            createdAt: '2026-10-20T10:00:00+09:00',
            deletedAt: null,
            deletedByName: null
        })
    ));

    try {
        const result = data(await read());
        const progress = projectProgress(result, 13);
        assert.deepEqual(
            [progress.completedTaskCount, progress.totalTaskCount, progress.progressPercent],
            [23, 160, 14.38]
        );
    } finally {
        inserted.forEach(task => taskStore.replaceStoredProjectTask({
            ...task,
            deletedAt: '2026-10-20T10:01:00+09:00',
            deletedByName: '테스트 사용자'
        }));
    }
});

test('keeps an incomplete assignment after its Project participation ended', async () => {
    const retained = taskStore.insertStoredProjectTask({
        workspaceId,
        projectId: 11,
        taskTypeId: 1,
        content: '이전 참여자의 기존 배정',
        assigneeProjectMemberId: projectStore.getProjectMemberId(11, 103),
        assigneeWorkspaceMemberId: 103,
        startDate: null,
        endDate: null,
        workerAmount: '0.00',
        status: 'PROGRESS',
        completedAt: null,
        version: 1,
        createdAt: '2026-10-20T10:00:00+09:00',
        deletedAt: null,
        deletedByName: null
    });

    try {
        const result = data(await read());
        const progress = projectProgress(result, 11);
        assert.deepEqual(
            [progress.completedTaskCount, progress.totalTaskCount, progress.progressPercent],
            [3, 5, 60]
        );
        assert.deepEqual(workerLoad(result, 103), {
            workspaceMemberId: 103,
            name: '김관리',
            assignedTaskCount: 1,
            inProgressTaskCount: 1
        });
    } finally {
        taskStore.replaceStoredProjectTask({
            ...retained,
            deletedAt: '2026-10-20T10:01:00+09:00',
            deletedByName: '테스트 사용자'
        });
    }
});

test('reflects a normal Task creation and completion without stale counts', async () => {
    const mutation = data(await taskApi.createProjectTask(workspaceId, 15, {
        taskTypeId: 4,
        assigneeProjectMemberId: projectStore.getProjectMemberId(15, 101),
        content: '운영 현황 집계 회귀',
        startDate: null,
        endDate: null,
        workerAmount: '0.00'
    }, ownerContext));
    let task = mutation.task;
    let result = data(await read());

    assert.deepEqual(
        [
            projectProgress(result, 15).completedTaskCount,
            projectProgress(result, 15).totalTaskCount,
            projectProgress(result, 15).progressPercent
        ],
        [0, 2, 0]
    );
    assert.equal(workerLoad(result, 101).assignedTaskCount, 2);

    for (const status of ['PROGRESS', 'REVIEW', 'COMPLETED']) {
        task = data(await taskApi.changeProjectTaskStatus(
            workspaceId,
            15,
            task.taskId,
            { status, expectedVersion: task.version },
            ownerContext
        )).task;
    }

    result = data(await read());
    assert.deepEqual(
        [
            projectProgress(result, 15).completedTaskCount,
            projectProgress(result, 15).totalTaskCount,
            projectProgress(result, 15).progressPercent
        ],
        [1, 2, 50]
    );
    assert.deepEqual(workerLoad(result, 101), {
        workspaceMemberId: 101,
        name: '테스트 사용자',
        assignedTaskCount: 1,
        inProgressTaskCount: 0
    });
});

test('uses the target workspace membership and rejects invalid or forbidden callers', async () => {
    const [ownerSnapshot, adminSnapshot] = await Promise.all([
        read(),
        read(workspaceId, 24603)
    ]).then(responses => responses.map(data));
    assert.deepEqual(adminSnapshot, ownerSnapshot);

    const secondWorkspace = data(await read(2, 24621));
    assert.deepEqual(
        secondWorkspace.projectProgress.map(project => project.projectId),
        [32, 31]
    );

    const responses = await Promise.all([
        read(0, 0),
        read(0, ownerUserId),
        read(workspaceId, 0),
        read(workspaceId, 24621),
        read(7, ownerUserId),
        read(2, ownerUserId)
    ]);
    assert.deepEqual(
        responses.map(response => response.success ? null : response.errorCode),
        [
            'UNAUTHORIZED_SESSION',
            'INVALID_INPUT_VALUE',
            'UNAUTHORIZED_SESSION',
            'FORBIDDEN_WORKSPACE_ACCESS',
            'FORBIDDEN_WORKSPACE_ACCESS',
            'FORBIDDEN_WORKSPACE_ADMIN'
        ]
    );

    operations.setDashboardOperationsMockScenario('SERVER_ERROR');
    try {
        const serverError = await read();
        assert.equal(serverError.success, false);
        assert.equal(serverError.errorCode, 'INTERNAL_SERVER_ERROR');
    } finally {
        operations.setDashboardOperationsMockScenario('SUCCESS');
    }
});

test('returns five zero statuses and empty rows for a new workspace', async () => {
    const emptyOwner = {
        userId: 99001,
        email: 'dashboard-empty@yms.test',
        name: '빈 제작팀 소유자',
        roles: ['CREATOR'],
        profileSetupRequired: false
    };
    const workspace = data(await workspaceApi.createWorkspace({
        name: 'Dashboard Empty Team'
    }, emptyOwner));
    const result = data(await read(workspace.workspaceId, emptyOwner.userId));

    assert.deepEqual(
        result.statusDistribution.map(item => [item.status, item.count]),
        [
            ['PLANNING', 0],
            ['EDITING', 0],
            ['REVIEW', 0],
            ['UPLOADED', 0],
            ['CANCELLED', 0]
        ]
    );
    assert.deepEqual(result.projectProgress, []);
    assert.deepEqual(result.workerLoad, []);
});

/** 각 탭의 Mock 멤버십을 독립된 모듈 그래프에서 조회합니다. */
async function dashboardTab(t) {
    const server = await createServer({
        configFile: false,
        optimizeDeps: { noDiscovery: true },
        server: { middlewareMode: true, ws: false },
        appType: 'custom'
    });
    t.after(() => server.close());
    const [operations, summary, schedule, members, workspaces] = await Promise.all([
        '/src/api/dashboard/operations.ts',
        '/src/api/dashboard/summary.ts',
        '/src/api/dashboard/schedule.ts',
        '/src/api/workspaces/members.ts',
        '/src/api/workspaces/workspaces.ts'
    ].map(path => server.ssrLoadModule(path)));
    return { server, operations, summary, schedule, members, workspaces };
}

test('rejects invalid schedule ranges and filter values before returning mock results', async t => {
    const { schedule } = await dashboardTab(t);
    const range = { startDate: '2026-10-01', endDate: '2026-10-31' };
    const cases = [
        [{ startDate: undefined }, 'INVALID_DATE_RANGE'],
        [{ startDate: '2026-02-30' }, 'INVALID_DATE_RANGE'],
        [{ endDate: '2026-09-30' }, 'INVALID_DATE_RANGE'],
        [{ role: 'MINE' }, 'INVALID_INPUT_VALUE'],
        [{ mineOnly: 'false' }, 'INVALID_INPUT_VALUE'],
        [{ status: 'INVALID' }, 'INVALID_INPUT_VALUE'],
        [{ channelId: 0 }, 'INVALID_INPUT_VALUE'],
        [{ keyword: '가'.repeat(51) }, 'INVALID_INPUT_VALUE']
    ];
    await Promise.all(cases.map(async ([filters, expected]) => {
        const result = await schedule.getDashboardSchedule(workspaceId, { ...range, ...filters }, ownerContext);
        assert.equal(result.success, false);
        assert.equal(result.errorCode, expected);
    }));
});

test('combines mineOnly and professional roles for both calendar and Seoul deadlines', async t => {
    const { server, schedule } = await dashboardTab(t);
    const tasks = await server.ssrLoadModule('/src/api/projects/projectTaskStore.ts');
    t.mock.timers.enable({ apis: ['Date'], now: new Date('2026-10-21T16:00:00Z') });

    // 같은 프로젝트에서 나와 다른 편집자의 마감일을 맞추고 시작일만 있는 작업도 포함합니다.
    tasks.replaceStoredProjectTask({
        ...tasks.readStoredProjectTask(workspaceId, 11, 103),
        status: 'WAITING', completedAt: null, endDate: '2026-10-22'
    });
    tasks.replaceStoredProjectTask({
        ...tasks.readStoredProjectTask(workspaceId, 11, 104),
        status: 'WAITING', completedAt: null, startDate: '2026-10-22', endDate: null
    });

    const cases = [
        [{}, [101, 102, 103, 104], [102, 103]],
        [{ role: 'THUMBNAILER' }, [101, 102], [102]],
        [{ mineOnly: true }, [103, 104], [103]],
        [{ role: 'EDITOR', mineOnly: true }, [103, 104], [103]],
        [{ role: 'THUMBNAILER', mineOnly: true }, [], []],
        [{ role: 'ALL', mineOnly: false }, [101, 102, 103, 104], [102, 103]]
    ];
    await Promise.all(cases.map(async ([filters, calendarIds, deadlineIds]) => {
        const result = data(await schedule.getDashboardSchedule(workspaceId, {
            startDate: '2026-10-01', endDate: '2026-10-31',
            status: 'REVIEW', channelId: 1, keyword: '카메라', ...filters
        }, ownerContext));
        const message = JSON.stringify(filters);
        assert.deepEqual(result.calendarEvents.map(item => item.taskId), calendarIds, message);
        assert.deepEqual(result.todayDeadlines.map(item => item.taskId), deadlineIds, message);
        assert.ok(result.todayDeadlines.every(item => !('workerAmount' in item) && !('startDate' in item)));
    }));
});

/** 송신 탭에는 storage 이벤트를 돌려주지 않고 수신 탭에만 저장·삭제 신호를 전달합니다. */
function roleSignals(t) {
    const target = new EventTarget();
    const signals = [];
    target.localStorage = {
        setItem: (key, newValue) => signals.push({ key, newValue }),
        removeItem: key => signals.push({ key, newValue: null })
    };
    const previous = Object.getOwnPropertyDescriptor(globalThis, 'window');
    Object.defineProperty(globalThis, 'window', { configurable: true, value: target });
    t.after(() => {
        if (previous) Object.defineProperty(globalThis, 'window', previous);
        else Reflect.deleteProperty(globalThis, 'window');
    });
    return {
        signals,
        deliver: signal => target.dispatchEvent(Object.assign(new Event('storage'), signal))
    };
}

test('notifies an open dashboard of an ADMIN downgrade during a schedule request', async t => {
    const tab = await dashboardTab(t);
    const { signals } = roleSignals(t);
    const change = role => tab.members.updateWorkspaceMemberRole(workspaceId, 101, role, 24602);
    data(await change('ADMIN'));
    const updates = [];
    const unsubscribe = tab.members.subscribeMockWorkspaceRoleChanges(
        ownerUserId, (id, role) => updates.push([id, role])
    );
    const pending = change('MEMBER');
    const schedule = tab.schedule.getDashboardSchedule(workspaceId, {
        startDate: '2026-10-01', endDate: '2026-10-31'
    }, { userId: ownerUserId, workspaceRole: 'ADMIN' });
    data(await pending);
    assert.deepEqual(updates, [[workspaceId, 'MEMBER']]);
    const task = data(await schedule).calendarEvents.find(event => event.taskId === 141);
    assert.ok(task && !Object.hasOwn(task, 'workerAmount'));
    const sent = signals.length;
    const denied = await tab.members.updateWorkspaceMemberRole(workspaceId, 101, 'OWNER', ownerUserId);
    assert.equal(denied.errorCode, 'WORKSPACE_ROLE_CHANGE_FORBIDDEN');
    assert.equal(signals.length, sent);
    unsubscribe();
    data(await change('ADMIN'));
    assert.deepEqual(updates, [[workspaceId, 'MEMBER']]);
});

test('keeps the original role when publishing the change to other tabs fails', async t => {
    const tab = await dashboardTab(t);
    roleSignals(t);
    t.mock.method(window.localStorage, 'setItem', () => { throw new Error('Storage full'); });
    const result = await tab.members.updateWorkspaceMemberRole(workspaceId, 101, 'MEMBER', ownerUserId);
    assert.equal(result.errorCode, 'INTERNAL_SERVER_ERROR');
    assert.equal(tab.members.findActiveWorkspaceMemberByUserId(workspaceId, ownerUserId).workspaceRole, 'OWNER');
});

test('synchronizes OWNER self-demotion to an open tab without changing another workspace', async t => {
    const sender = await dashboardTab(t);
    const receiver = await dashboardTab(t);
    const { signals, deliver } = roleSignals(t);
    const updates = [];
    const unsubscribe = receiver.members.subscribeMockWorkspaceRoleChanges(
        ownerUserId, (id, role) => updates.push([id, role])
    );
    const read = () => receiver.operations.getDashboardOperations(workspaceId, ownerUserId);
    const teams = async () => data(await receiver.workspaces.getWorkspaces(ownerUserId));
    const other = (await teams()).find(team => team.workspaceId === 2);
    data(await read());
    data(await sender.members.updateWorkspaceMemberRole(workspaceId, 101, 'MEMBER', ownerUserId));
    const [update, removal] = signals;
    assert.equal(removal.newValue, null);
    const message = JSON.parse(update.newValue);
    for (const newValue of [
        '{',
        'null',
        JSON.stringify({ ...message, userId: 24602 }),
        JSON.stringify({ ...message, workspaceMemberId: 102 }),
        JSON.stringify({ ...message, actorUserId: 24604 }),
        JSON.stringify({ ...message, workspaceRole: 'INVALID' })
    ]) {
        deliver({ ...update, newValue });
    }
    assert.deepEqual(updates, []);
    const inFlight = read();
    deliver(update);
    deliver(removal);
    deliver(update);
    assert.deepEqual(updates, [[workspaceId, 'MEMBER']]);
    assert.equal(signals.length, 2);
    assert.equal((await inFlight).errorCode, 'FORBIDDEN_WORKSPACE_ADMIN');
    assert.equal((await read()).errorCode, 'FORBIDDEN_WORKSPACE_ADMIN');
    const current = await teams();
    assert.equal(current.find(team => team.workspaceId === workspaceId).myRole, 'MEMBER');
    assert.deepEqual(current.find(team => team.workspaceId === 2), other);
    const summary = data(await receiver.summary.getDashboardSummary(workspaceId, ownerContext));
    assert.equal(summary.progressProjectCount, 3);
    const schedule = data(await receiver.schedule.getDashboardSchedule(workspaceId, {
        startDate: '2026-10-01', endDate: '2026-10-31'
    }, ownerContext));
    const task = schedule.calendarEvents.find(event => event.taskId === 141);
    assert.ok(task && !Object.hasOwn(task, 'workerAmount'));
    unsubscribe();
});

test('applies an owner handover in order before checking the last owner in a second tab', async t => {
    const sender = await dashboardTab(t);
    const receiver = await dashboardTab(t);
    const { signals, deliver } = roleSignals(t);
    const updates = [];
    const unsubscribe = receiver.members.subscribeMockWorkspaceRoleChanges(
        24621, (id, role) => updates.push([id, role])
    );

    // 제작팀 2의 유일한 소유자가 후임자를 먼저 지정한 뒤 자신의 권한을 낮춥니다.
    data(await sender.members.updateWorkspaceMemberRole(2, 202, 'OWNER', 24621));
    data(await sender.members.updateWorkspaceMemberRole(2, 201, 'MEMBER', 24621));
    signals.forEach(deliver);
    assert.deepEqual(updates, [[2, 'MEMBER']]);
    assert.equal(receiver.members.findActiveWorkspaceMemberByUserId(2, 24601).workspaceRole, 'OWNER');
    assert.equal((await receiver.operations.getDashboardOperations(2, 24621)).errorCode,
        'FORBIDDEN_WORKSPACE_ADMIN');
    unsubscribe();
});

test('blocks the last owner after a co-owner steps down in another tab', async t => {
    const sender = await dashboardTab(t);
    const receiver = await dashboardTab(t);
    const { signals, deliver } = roleSignals(t);
    const updates = [];
    const unsubscribe = receiver.members.subscribeMockWorkspaceRoleChanges(
        ownerUserId, (id, role) => updates.push([id, role])
    );
    data(await sender.members.updateWorkspaceMemberRole(workspaceId, 102, 'MEMBER', 24602));
    signals.forEach(deliver);
    assert.deepEqual(updates, []);
    const result = await receiver.members.updateWorkspaceMemberRole(workspaceId, 101, 'MEMBER', ownerUserId);
    assert.equal(result.errorCode, 'LAST_WORKSPACE_OWNER');
    assert.equal(signals.length, 2);
    data(await receiver.operations.getDashboardOperations(workspaceId, ownerUserId));
    unsubscribe();
});

test('rechecks the latest account role and workspace access across Dashboard reads', async t => {
    const {
        operations: isolatedOperations, summary: isolatedSummary, schedule: isolatedSchedule,
        members: isolatedMembers, workspaces: isolatedWorkspaces
    } = await dashboardTab(t);

    const userId = 24601;
    const staleAdminContext = { userId, workspaceRole: 'ADMIN' };
    const october = { startDate: '2026-10-01', endDate: '2026-10-31' };
    const changeRole = role => isolatedMembers.updateWorkspaceMemberRole(
        workspaceId, 101, role, 24602
    );
    const readWorkspaces = async () => data(await isolatedWorkspaces.getWorkspaces(userId));
    const summaryCount = async () => data(await isolatedSummary.getDashboardSummary(
        workspaceId, staleAdminContext
    )).progressProjectCount;
    const otherWorkerTask = async () => {
        const schedule = data(await isolatedSchedule.getDashboardSchedule(
            workspaceId, october, staleAdminContext
        ));
        const task = schedule.calendarEvents.find(event => event.taskId === 141);
        assert.ok(task, 'VIEW 참여 프로젝트의 다른 담당자 일정은 계속 표시합니다.');
        return task;
    };

    data(await changeRole('ADMIN'));
    const adminWorkspaces = await readWorkspaces();
    const otherWorkspace = adminWorkspaces.find(item => item.workspaceId === 2);
    assert.ok(otherWorkspace);
    assert.deepEqual([
        adminWorkspaces.find(item => item.workspaceId === workspaceId)?.myRole,
        await summaryCount()
    ], ['ADMIN', 4]);
    assert.equal((await otherWorkerTask()).workerAmount, '500000.00');

    data(await changeRole('MEMBER'));
    const memberWorkspaces = await readWorkspaces();
    assert.deepEqual([
        memberWorkspaces.find(item => item.workspaceId === workspaceId)?.myRole,
        await summaryCount()
    ], ['MEMBER', 3]);
    const memberOperations = await isolatedOperations.getDashboardOperations(
        workspaceId, userId
    );
    assert.equal(memberOperations.errorCode, 'FORBIDDEN_WORKSPACE_ADMIN');

    assert.equal(Object.hasOwn(await otherWorkerTask(), 'workerAmount'), false);

    isolatedMembers.invalidateMockWorkspaceMembership(workspaceId, userId);
    const [operationsFailure, summaryFailure, scheduleFailure, remainingWorkspaces]
        = await Promise.all([
            isolatedOperations.getDashboardOperations(workspaceId, userId),
            isolatedSummary.getDashboardSummary(workspaceId, staleAdminContext),
            isolatedSchedule.getDashboardSchedule(
                workspaceId, october, staleAdminContext
            ),
            readWorkspaces()
        ]);
    assert.deepEqual(
        [operationsFailure, summaryFailure, scheduleFailure]
            .map(response => response.errorCode),
        Array(3).fill('FORBIDDEN_WORKSPACE_ACCESS')
    );
    assert.equal(remainingWorkspaces.some(
        item => item.workspaceId === workspaceId
    ), false);
    assert.deepEqual(
        remainingWorkspaces.find(item => item.workspaceId === 2),
        otherWorkspace
    );
});
