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

test('rechecks the latest account role and workspace access across Dashboard reads', async () => {
    // 권한·접근 무효화는 전역 fixture를 바꾸므로 독립 모듈 그래프에서 검증합니다.
    const isolatedVite = await createServer({
        configFile: false,
        server: { middlewareMode: true, ws: false },
        appType: 'custom'
    });

    try {
        const [isolatedOperations, isolatedSummary, isolatedSchedule,
            isolatedMembers, isolatedWorkspaces] = await Promise.all([
            '/src/api/dashboard/operations.ts',
            '/src/api/dashboard/summary.ts',
            '/src/api/dashboard/schedule.ts',
            '/src/api/workspaces/members.ts',
            '/src/api/workspaces/workspaces.ts'
        ].map(path => isolatedVite.ssrLoadModule(path)));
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
    } finally {
        await isolatedVite.close();
    }
});
