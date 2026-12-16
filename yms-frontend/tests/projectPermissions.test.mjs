import assert from 'node:assert/strict';
import { after, test } from 'node:test';
import { createServer } from 'vite';

const vite = await createServer({ configFile: false, server: { middlewareMode: true, ws: false }, appType: 'custom' });
after(() => vite.close());

const projects = await vite.ssrLoadModule('/src/api/projects/projects.ts');
const tasks = await vite.ssrLoadModule('/src/api/projects/projectTasks.ts');
const members = await vite.ssrLoadModule('/src/api/projects/projectMembers.ts');
const youtube = await vite.ssrLoadModule('/src/api/projects/youtube.ts');
const workspaces = await vite.ssrLoadModule('/src/api/workspaces/members.ts');
const projectStore = await vite.ssrLoadModule('/src/api/projects/projectStore.ts');
const taskStore = await vite.ssrLoadModule('/src/api/projects/projectTaskStore.ts');

const owner = { userId: 24601, userName: '테스트 사용자', workspaceRole: 'OWNER' };
const admin = { userId: 24603, userName: '김관리', workspaceRole: 'ADMIN' };
const member = { userId: 24604, userName: '이편집', workspaceRole: 'MEMBER' };
const totals = ['workerAmount', 'directExpenseAmount', 'directRevenueAmount'];

function data(response) {
    assert.equal(response.success, true, response.message);
    return response.data;
}

function denied(response) {
    assert.equal(response.success, false);
    assert.equal(Object.hasOwn(response, 'data'), false);
}

function snapshot(workspaceId, projectId) {
    const rows = taskStore.readStoredProjectTasks(workspaceId, projectId);
    return {
        project: projectStore.readProject(workspaceId, projectId),
        tasks: rows,
        histories: rows.map(row => taskStore.readProjectTaskHistories(row.taskId))
    };
}

function addMember(userId, userName) {
    const { workspaceMemberId } = data(workspaces.activateMockWorkspaceMember(1, {
        userId, name: userName, email: `worker-${userId}@example.test`, roles: ['EDITOR'], profileSetupRequired: false
    }));
    return { userId, userName, workspaceMemberId, workspaceRole: 'MEMBER' };
}

test('uses team 2 VIEW and EDIT permissions even when team 1 OWNER is supplied', async () => {
    const before = snapshot(2, 31);
    const list = data(await projects.getWorkspaceProjects(2, {}, owner));
    const viewer = list.items.find(item => item.projectId === 31);
    assert.equal(viewer.myAccessRole, 'PROJECT_VIEWER');
    assert.equal(Object.hasOwn(viewer.currentPerformance, 'estimatedRevenue'), false);

    const project = data(await projects.getWorkspaceProject(2, 31, owner));
    for (const field of totals) assert.equal(Object.hasOwn(project, field), false, field);
    const page = data(await tasks.getProjectTasks(2, 31, {}, owner));
    const task = data(await tasks.getProjectTask(2, 31, 201, owner));
    assert.deepEqual(page.items, [task]);
    assert.equal(Object.hasOwn(task, 'workerAmount'), false);
    assert.equal(task.canEdit, false);
    assert.equal(task.canChangeStatus, false);

    denied(await projects.updateWorkspaceProjectStatus(2, 31, 'CANCELLED', owner));
    denied(await tasks.changeProjectTaskStatus(2, 31, 201, { status: 'REVIEW', expectedVersion: task.version }, owner));
    assert.deepEqual(snapshot(2, 31), before);

    // 같은 팀의 EDIT 참여자는 제작 상태를 저장할 수 있지만 관리자 전용 프로젝트 금액은 받지 않습니다.
    const edited = data(await projects.updateWorkspaceProjectStatus(2, 32, 'REVIEW', owner));
    assert.equal(edited.status, 'REVIEW');
    for (const field of totals) assert.equal(Object.hasOwn(edited, field), false, field);
    denied(await projects.deleteWorkspaceProject(2, 32, owner));
    assert.equal(projectStore.readProject(2, 32).status, 'REVIEW');
});

test('rejects foreign projects, non-members, inactive members and non-participants even with an ADMIN role', async () => {
    denied(await projects.getWorkspaceProjects(2, {}, admin));
    const cases = [
        [1, 31, 201, owner],
        [2, 31, 201, admin],
        [1, 11, 101, { ...admin, userId: 24605 }],
        [1, 11, 101, { ...admin, userId: 24606 }],
        [1, 15, 151, { ...member, workspaceRole: 'ADMIN' }]
    ];
    for (const [workspaceId, projectId, taskId, actor] of cases) {
        const actualWorkspaceId = projectId === 31 ? 2 : 1;
        const before = snapshot(actualWorkspaceId, projectId);
        const responses = await Promise.all([
            projects.getWorkspaceProject(workspaceId, projectId, actor),
            tasks.getProjectTasks(workspaceId, projectId, {}, actor),
            tasks.getProjectTask(workspaceId, projectId, taskId, actor),
            tasks.getProjectTaskHistories(workspaceId, projectId, taskId, actor),
            projects.updateWorkspaceProjectStatus(workspaceId, projectId, 'CANCELLED', actor),
            tasks.deleteProjectTask(workspaceId, projectId, taskId, { expectedVersion: 1 }, actor)
        ]);
        responses.forEach(denied);
        assert.deepEqual(snapshot(actualWorkspaceId, projectId), before);
    }
});

test('uses the current OWNER or ADMIN role when a previous MEMBER role is supplied', async () => {
    for (const user of [owner, admin]) {
        const actor = { ...user, workspaceRole: 'MEMBER' };
        const project = data(await projects.getWorkspaceProject(1, 12, actor));
        for (const field of totals) assert.equal(Object.hasOwn(project, field), true, field);
        const task = data(await tasks.getProjectTask(1, 12, 111, actor));
        assert.equal(task.workerAmount, '100000.00');
        assert.equal(task.canEdit, false);
    }
});

test('an EDIT participant cannot reveal or change revenue through a publication with a stale ADMIN role', async () => {
    const actor = { ...member, workspaceRole: 'ADMIN' };
    const before = snapshot(1, 11);
    const response = await youtube.updateYouTubePublicationRevenue(1, 11, 101, 1002, {
        expectedVersion: 0, revenueOption: 'DISABLED'
    }, actor);
    assert.equal(response.errorCode, 'PUBLICATION_REVENUE_FORBIDDEN');
    assert.deepEqual(snapshot(1, 11), before);

    const project = data(await youtube.syncYouTubePublication(1, 11, 101, 1002, actor));
    for (const field of totals) assert.equal(Object.hasOwn(project, field), false, field);
    const content = project.videoContents.find(item => item.videoContentId === 101);
    assert.equal(Object.hasOwn(content.currentPerformance, 'estimatedRevenue'), false);
    const publication = content.publications.find(item => item.publicationId === 1002);
    assert.equal(Object.hasOwn(publication, 'appliedRate'), false);
    assert.equal(Object.hasOwn(publication, 'revenueOption'), false);
});

test('rechecks workspace membership when delayed project reads and writes complete', async () => {
    const actor = addMember(87003, '권한 회수');
    data(await members.addProjectMembers(1, 15, {
        workspaceMemberIds: [actor.workspaceMemberId], permissionLevel: 'EDIT'
    }, owner));
    const pending = Promise.all([
        projects.getWorkspaceProject(1, 15, actor),
        tasks.getProjectTask(1, 15, 151, actor),
        projects.updateWorkspaceProjectStatus(1, 15, 'CANCELLED', actor),
        tasks.deleteProjectTask(1, 15, 151, { expectedVersion: 1 }, actor)
    ]);
    workspaces.invalidateMockWorkspaceMembership(1, actor.userId);
    const revoked = snapshot(1, 15);
    (await pending).forEach(denied);
    assert.deepEqual(snapshot(1, 15), revoked);
});

test('cross-tab workspace revocation ends VIEW and EDIT until explicit project re-entry', async () => {
    const teamOwner = { userId: 24621, userName: '샘플 크리에이터', workspaceRole: 'OWNER' };
    const actor = { ...owner, workspaceRole: 'MEMBER' };
    const assigned = data(await tasks.getProjectTask(2, 32, 202, actor));
    assert.equal(assigned.canEdit, true);
    const projectMemberId = assigned.assigneeProjectMemberId;
    workspaces.invalidateMockWorkspaceMembership(2, actor.userId);
    workspaces.invalidateMockWorkspaceMembership(2, actor.userId);
    const left = projectStore.readProjectMemberMeta(32, 202);
    assert.ok(left.leftAt);
    const exits = projectStore.readProjectMemberHistories(projectMemberId).filter(entry => entry.eventType === 'LEFT');
    assert.equal(exits.length, 1);
    assert.equal(exits[0].changeSource, 'WORKSPACE_MEMBERSHIP');
    assert.equal(exits[0].changedAt, left.leftAt);

    const rejoined = data(workspaces.activateMockWorkspaceMember(2, {
        userId: actor.userId, name: actor.userName, email: 'test@test.com', roles: ['EDITOR'], profileSetupRequired: false
    }));
    assert.equal(rejoined.workspaceMemberId, 202);
    const before = snapshot(2, 32);
    const blocked = await Promise.all([
        projects.getWorkspaceProject(2, 31, actor),
        projects.getWorkspaceProject(2, 32, actor),
        tasks.getProjectTask(2, 32, 202, actor),
        tasks.getProjectTaskHistories(2, 32, 202, actor),
        projects.updateWorkspaceProjectStatus(2, 32, 'CANCELLED', actor),
        tasks.deleteProjectTask(2, 32, 202, { expectedVersion: assigned.version }, actor)
    ]);
    blocked.forEach(denied);
    assert.deepEqual(snapshot(2, 32), before);
    assert.equal(data(await projects.getWorkspaceProjects(2, {}, actor)).totalCount, 0);

    data(await members.addProjectMembers(2, 32, {
        workspaceMemberIds: [rejoined.workspaceMemberId], permissionLevel: 'EDIT'
    }, teamOwner));
    assert.deepEqual(data(await tasks.getProjectTask(2, 32, 202, actor)), assigned);
    assert.equal(projectStore.readProjectMemberHistories(projectMemberId).at(-1).eventType, 'REJOINED');
    denied(await projects.getWorkspaceProject(2, 31, actor));
});

test('a stale owner ID cannot restore ownership through membership reactivation or project re-entry', async () => {
    const former = addMember(87004, '이전 소유자');
    const { projectId } = data(await projects.createWorkspaceProject(1, {
        title: '소유권 이전', channelId: 1, videoType: 'LONG', status: 'EDITING'
    }, former));
    const { activeMembers } = data(await members.addProjectMembers(1, projectId, {
        workspaceMemberIds: [104], permissionLevel: 'EDIT'
    }, former));
    const targetId = activeMembers.find(item => item.userId === member.userId).projectMemberId;
    const formerId = activeMembers.find(item => item.userId === former.userId).projectMemberId;

    // 수신 탭에 이탈 전 소유자 ID가 남아 있어도 소유권 이전만이 관리 권한을 복구할 수 있습니다.
    workspaces.invalidateMockWorkspaceMembership(1, former.userId);
    assert.equal(addMember(former.userId, former.userName).workspaceMemberId, former.workspaceMemberId);
    const reentry = { workspaceMemberIds: [former.workspaceMemberId], permissionLevel: 'EDIT' };
    denied(await members.getProjectMemberHistories(1, projectId, formerId, former));
    denied(await members.addProjectMembers(1, projectId, reentry, former));
    denied(await members.addProjectMembers(1, projectId, reentry, owner));
    data(await members.transferProjectOwnership(1, projectId, targetId, owner));
    data(await members.addProjectMembers(1, projectId, reentry, member));
    assert.equal(data(await members.getProjectMembers(1, projectId, former)).canManage, false);
    data(await members.transferProjectOwnership(1, projectId, formerId, member));
    assert.equal(data(await members.getProjectMembers(1, projectId, former)).canManage, true);
});

async function openWorkspaceTabs(t) {
    // 탭별로 독립된 Mock 저장소를 열고 탈퇴 시 실제 발행된 이벤트를 전달합니다.
    const openTab = async () => {
        const server = await createServer({
            configFile: false, optimizeDeps: { noDiscovery: true },
            server: { middlewareMode: true, ws: false }, appType: 'custom'
        });
        t.after(() => server.close());
        return {
            members: await server.ssrLoadModule('/src/api/projects/projectMembers.ts'),
            projects: await server.ssrLoadModule('/src/api/projects/projects.ts'),
            groups: await server.ssrLoadModule('/src/api/projectGroups/projectGroups.ts'),
            tasks: await server.ssrLoadModule('/src/api/projects/projectTasks.ts'),
            youtube: await server.ssrLoadModule('/src/api/projects/youtube.ts'),
            analytics: await server.ssrLoadModule('/src/api/analytics/analytics.ts'),
            finance: await server.ssrLoadModule('/src/api/finance/financialEntries.ts'),
            workspaces: await server.ssrLoadModule('/src/api/workspaces/members.ts'),
            teams: await server.ssrLoadModule('/src/api/workspaces/workspaces.ts'),
            storage: await server.ssrLoadModule('/src/workspace/workspaceSelectionStorage.ts')
        };
    };
    const source = await openTab();
    const target = await openTab();
    let payload;
    for (const key of ['sessionStorage', 'localStorage']) {
        const previous = Object.getOwnPropertyDescriptor(globalThis, key);
        const value = {
            getItem: () => null,
            setItem: (name, raw) => { if (name === source.storage.WORKSPACE_INVALIDATION_EVENT_KEY) payload = raw; },
            removeItem: () => {}
        };
        Object.defineProperty(globalThis, key, { configurable: true, value });
        t.after(() => {
            if (previous) Object.defineProperty(globalThis, key, previous);
            else Reflect.deleteProperty(globalThis, key);
        });
    }

    const leaveAndRejoin = async () => {
        data(await source.workspaces.leaveWorkspace(1, owner.userId));
        source.storage.broadcastWorkspaceInvalidation(owner.userId, 1);
        const event = target.storage.parseWorkspaceInvalidationEvent(payload);
        for (let i = 0; i < 2; i++) {
            target.workspaces.invalidateMockWorkspaceMembership(event.workspaceId, event.userId, event.projectChanges);
        }
        const rejoined = data(target.workspaces.activateMockWorkspaceMember(1, {
            userId: owner.userId, name: owner.userName, email: 'test@test.com', roles: ['EDITOR'], profileSetupRequired: false
        }));
        assert.equal(rejoined.ownedProjectCount, 0);
        const impact = data(await target.workspaces.getWorkspaceMemberDepartureImpact(1, 101, owner.userId));
        assert.deepEqual(impact.ownedProjects, []);
        assert.equal(impact.activeProjectParticipationCount, 0);
    };
    return { source, target, leaveAndRejoin };
}

/** 송신 탭이 발행한 변경을 수신 탭에 중복 전달하고, 수신 처리 중 재발행되는지 검사합니다. */
function membershipSignals(t, receiver, userId) {
    const target = new EventTarget();
    const signals = [];
    target.localStorage = {
        setItem: (key, newValue) => signals.push({ key, newValue }),
        removeItem: key => signals.push({ key, newValue: null })
    };
    const previous = Object.getOwnPropertyDescriptor(globalThis, 'window');
    Object.defineProperty(globalThis, 'window', { configurable: true, value: target });
    const removed = [];
    t.after(() => {
        if (previous) Object.defineProperty(globalThis, 'window', previous);
        else Reflect.deleteProperty(globalThis, 'window');
    });
    const deliverTwice = (destination = receiver) => {
        const pending = signals.splice(0);
        assert.ok(pending.some(event => event.newValue));
        const unsubscribe = destination.workspaces.subscribeMockWorkspaceMembershipChanges(userId, id => removed.push(id));
        try {
            for (const signal of [...pending, ...pending]) {
                target.dispatchEvent(Object.assign(new Event('storage'), signal));
            }
        } finally {
            unsubscribe();
        }
        assert.deepEqual(signals, []);
    };
    return { signals, removed, deliverTwice };
}

test('다른 탭에서 제외한 멤버는 다시 추가하거나 소유자로 지정할 수 없고 다른 멤버에게 이전 후 탈퇴할 수 있다', async t => {
    const { source: receiver, target: sender, leaveAndRejoin } = await openWorkspaceTabs(t);
    const request = { workspaceMemberIds: [103], permissionLevel: 'EDIT' };
    const projectMemberId = projectStore.getProjectMemberId(15, 103);
    const initial = data(await receiver.members.getProjectMemberCandidates(1, 11, owner));
    assert.ok(initial.some(item => item.workspaceMemberId === 103));
    data(await receiver.members.addProjectMembers(1, 15, request, owner));
    const { removed, deliverTwice } = membershipSignals(t, receiver, owner.userId);
    data(await sender.workspaces.removeWorkspaceMember(1, 103, owner.userId, 'ADMIN'));
    deliverTwice();
    assert.deepEqual(removed, []);
    assert.equal(receiver.workspaces.findActiveWorkspaceMemberByUserId(1, admin.userId), null);
    const [candidates, add, transfer, history] = await Promise.all([
        receiver.members.getProjectMemberCandidates(1, 11, owner),
        receiver.members.addProjectMembers(1, 11, request, owner),
        receiver.members.transferProjectOwnership(1, 15, projectMemberId, owner),
        receiver.members.getProjectMemberHistories(1, 15, projectMemberId, owner)
    ]);
    assert.ok(!data(candidates).some(item => item.workspaceMemberId === 103));
    assert.equal(add.errorCode, 'PROJECT_MEMBER_STATE_CHANGED');
    assert.equal(transfer.errorCode, 'PROJECT_MEMBER_STATE_CHANGED');
    assert.deepEqual(data(history).filter(item => item.eventType === 'LEFT').map(item => item.changeSource), ['WORKSPACE_MEMBERSHIP']);

    data(await receiver.members.addProjectMembers(1, 15, { workspaceMemberIds: [104], permissionLevel: 'EDIT' }, owner));
    for (const id of [11, 15]) {
        data(await receiver.members.transferProjectOwnership(1, id, projectStore.getProjectMemberId(id, 104), owner));
    }
    await leaveAndRejoin();
    assert.equal(sender.workspaces.findActiveWorkspaceMemberByUserId(1, member.userId).ownedProjectCount, 3);
});

test('다른 탭에서 먼저 소유권을 이전한 경우 이전 소유자가 탈퇴하기 전에도 새 소유자의 제외를 차단한다', async t => {
    const { source, target } = await openWorkspaceTabs(t);
    const projectMemberId = projectStore.getProjectMemberId(15, 103);
    data(await source.members.addProjectMembers(1, 15, { workspaceMemberIds: [103], permissionLevel: 'EDIT' }, owner));
    const { signals, removed, deliverTwice } = membershipSignals(t, target, owner.userId);
    data(await source.members.transferProjectOwnership(1, 15, projectMemberId, owner));
    deliverTwice();
    const result = await target.workspaces.removeWorkspaceMember(1, 103, owner.userId, 'ADMIN');
    assert.equal(result.errorCode, 'PROJECT_OWNERSHIP_TRANSFER_REQUIRED');
    assert.equal(target.workspaces.findActiveWorkspaceMemberByUserId(1, admin.userId).ownedProjectCount, 1);
    const history = data(await target.members.getProjectMemberHistories(1, 15, projectMemberId, owner));
    assert.equal(history.filter(item => item.eventType === 'OWNER_ASSIGNED').length, 1);
    assert.deepEqual(removed, []);
    assert.deepEqual(signals, []);
});

for (const { label, existing, collision, lateJoin } of [
    { label: '신규' },
    { label: '다른 탭을 열기 전 생성한', lateJoin: true },
    { label: '같은 번호의 서로 다른 신규', collision: true },
    { label: '기존', existing: true }
]) {
    test(`${label} 프로젝트의 소유권 이전과 삭제가 탈퇴 전에도 다른 탭의 제외 판단에 반영된다`, async t => {
        const { source, target } = await openWorkspaceTabs(t);
        const request = { title: '송신 탭 프로젝트', channelId: 1, videoType: 'LONG', status: 'EDITING' };
        // 두 탭이 독립적으로 같은 번호를 먼저 발급한 경우 수신 탭의 원본이 교체되거나 삭제되면 안 됩니다.
        const local = collision
            ? data(await target.projects.createWorkspaceProject(1, { ...request, title: '수신 탭 프로젝트' }, member))
            : null;
        const { signals, deliverTwice } = membershipSignals(t, target, owner.userId);
        const project = existing
            ? data(await source.projects.getWorkspaceProject(1, 15, owner))
            : data(await source.projects.createWorkspaceProject(1, request, owner));
        const { projectId, title } = project;
        if (local) assert.equal(projectId, local.projectId);
        if (lateJoin) {
            // 생성 당시 열려 있지 않은 탭은 소유권 이전부터 수신합니다.
            signals.length = 0;
        } else if (!existing) {
            deliverTwice();
            assert.equal(target.workspaces.findActiveWorkspaceMemberByUserId(1, owner.userId).ownedProjectCount, 3);
        }

        data(await source.members.addProjectMembers(1, projectId, { workspaceMemberIds: [103], permissionLevel: 'EDIT' }, owner));
        data(await source.members.transferProjectOwnership(1, projectId, projectStore.getProjectMemberId(projectId, 103), owner));
        deliverTwice();
        const ownedCount = () => target.workspaces.findActiveWorkspaceMemberByUserId(1, admin.userId).ownedProjectCount;
        const impact = async () => data(await target.workspaces.getWorkspaceMemberDepartureImpact(1, 103, owner.userId));
        const remove = () => target.workspaces.removeWorkspaceMember(1, 103, owner.userId, 'ADMIN');
        assert.equal(ownedCount(), 1);
        assert.equal(target.workspaces.findActiveWorkspaceMemberByUserId(1, owner.userId).ownedProjectCount, existing ? 1 : 2);
        const { ownedProjects } = await impact();
        assert.deepEqual(ownedProjects.map(item => item.title), [title]);
        assert.equal((await remove()).errorCode, 'PROJECT_OWNERSHIP_TRANSFER_REQUIRED');
        assert.equal((await target.workspaces.leaveWorkspace(1, admin.userId)).errorCode, 'PROJECT_OWNERSHIP_TRANSFER_REQUIRED');

        if (local) {
            // 수신 탭의 다른 번호로 역방향 이전과 삭제를 요청해도 송신 탭에서는 원본에 반영해야 합니다.
            const receivedId = ownedProjects[0].projectId;
            assert.notEqual(receivedId, local.projectId);
            const received = data(await target.projects.getWorkspaceProject(1, receivedId, owner));
            assert.equal(received.ownerWorkspaceMemberId, 103);
            const formerId = projectStore.getProjectMemberId(receivedId, 101);
            data(await target.members.transferProjectOwnership(1, receivedId, formerId, owner));
            deliverTwice(source);
            assert.equal(data(await source.projects.getWorkspaceProject(1, projectId, owner)).ownerWorkspaceMemberId, 101);
            data(await target.projects.deleteWorkspaceProject(1, receivedId, owner));
            deliverTwice(source);
            denied(await source.projects.getWorkspaceProject(1, projectId, owner));
        } else {
            data(await source.projects.deleteWorkspaceProject(1, projectId, owner));
            deliverTwice();
        }
        assert.equal(ownedCount(), 0);
        assert.deepEqual((await impact()).ownedProjects, []);
        assert.equal(data(await remove()).status, 'REMOVED');
        if (local) assert.deepEqual(data(await target.projects.getWorkspaceProject(1, local.projectId, member)), local);
    });
}

test('다른 탭에서 EDIT를 VIEW로 변경하고 참여를 종료하면 명시적 재참여 전까지 권한을 복구하지 않는다', async t => {
    const { source, target } = await openWorkspaceTabs(t);
    const { deliverTwice } = membershipSignals(t, target, member.userId);
    const projectMemberId = projectStore.getProjectMemberId(11, 104);
    const otherTask = () => target.tasks.getProjectTask(1, 11, 103, member);
    const edit = () => target.projects.updateWorkspaceProjectStatus(1, 11, 'EDITING', member);
    const before = data(await otherTask());
    assert.equal(before.workerAmount, '180000.00');
    data(await source.members.updateProjectMemberPermission(1, 11, projectMemberId, 'VIEW', owner));
    deliverTwice();
    const [other, own, blocked] = await Promise.all([otherTask(), target.tasks.getProjectTask(1, 11, 102, member), edit()]);
    assert.equal(Object.hasOwn(data(other), 'workerAmount'), false);
    assert.equal(data(own).workerAmount, '650000.00');
    assert.equal(blocked.errorCode, 'PROJECT_EDIT_FORBIDDEN');

    data(await source.members.removeProjectMember(1, 11, projectMemberId, owner));
    deliverTwice();
    const afterRemoval = await Promise.all([otherTask(), target.projects.getWorkspaceProject(1, 11, member), edit()]);
    afterRemoval.forEach(denied);
    data(await source.members.addProjectMembers(1, 11, { workspaceMemberIds: [104], permissionLevel: 'EDIT' }, owner));
    deliverTwice();
    assert.deepEqual(data(await otherTask()), before);
    assert.equal(data(await edit()).status, 'EDITING');
    const history = data(await target.members.getProjectMemberHistories(1, 11, projectMemberId, owner));
    assert.deepEqual(history.map(item => item.eventType), ['REJOINED', 'LEFT', 'PERMISSION_CHANGED', 'BASELINE']);
});

test('소유권이 그대로여도 제작 상태와 보관·해제 변경이 다른 탭에 중복 없이 전달된다', async t => {
    const { source, target } = await openWorkspaceTabs(t);
    const { deliverTwice } = membershipSignals(t, target, owner.userId);
    const verify = async response => {
        const expected = data(await response);
        deliverTwice();
        const actual = data(await target.projects.getWorkspaceProject(1, 11, owner));
        assert.equal(actual.status, expected.status);
        assert.equal(actual.archivedAt, expected.archivedAt);
        assert.deepEqual(actual.statusHistory, expected.statusHistory);
        return actual;
    };
    await verify(source.projects.updateWorkspaceProjectStatus(1, 11, 'UPLOADED', owner));
    await verify(source.projects.setWorkspaceProjectArchived(1, 11, true, owner));
    // EDIT 참여자는 직접 보관 해제를 요청할 수 없지만 제작 단계로 되돌리면 보관이 해제됩니다.
    assert.equal((await source.projects.setWorkspaceProjectArchived(1, 11, false, member)).errorCode, 'PROJECT_ARCHIVE_FORBIDDEN');
    const restored = await verify(source.projects.updateWorkspaceProjectStatus(1, 11, 'EDITING', member));
    assert.equal(restored.status, 'EDITING');
    assert.equal(restored.archivedAt, null);
});

test('보관된 프로젝트의 소유권을 수신한 탭은 보관 해제 전까지 작업과 참여자 추가를 거부한다', async t => {
    const { source, target } = await openWorkspaceTabs(t);
    const { signals, deliverTwice } = membershipSignals(t, target, owner.userId);
    const assigneeProjectMemberId = projectStore.getProjectMemberId(11, 104);
    data(await source.projects.updateWorkspaceProjectStatus(1, 11, 'UPLOADED', owner));
    const archived = data(await source.projects.setWorkspaceProjectArchived(1, 11, true, owner));
    // 보관 이후에 열린 탭은 소유권 이전 알림만 받아도 보관 상태를 확인해야 합니다.
    signals.length = 0;
    data(await source.members.transferProjectOwnership(1, 11, assigneeProjectMemberId, owner));
    deliverTwice();

    const addTask = tab => tab.tasks.createProjectTask(1, 11, {
        taskTypeId: 1, assigneeProjectMemberId, workerAmount: '12345.00'
    }, owner);
    const addMember = tab => tab.members.addProjectMembers(1, 11, {
        workspaceMemberIds: [102], permissionLevel: 'EDIT'
    }, owner);
    await Promise.all([source, target].map(async tab => {
        const [project, task, participant] = await Promise.all([tab.projects.getWorkspaceProject(1, 11, owner), addTask(tab), addMember(tab)]);
        assert.equal(task.errorCode, 'TASK_MANAGEMENT_FORBIDDEN');
        assert.equal(participant.errorCode, 'INVALID_RESOURCE_STATE');
        assert.equal(data(project).ownerWorkspaceMemberId, 104);
        assert.equal(project.data.status, 'UPLOADED');
        assert.equal(project.data.archivedAt, archived.archivedAt);
    }));
    data(await source.projects.setWorkspaceProjectArchived(1, 11, false, owner));
    deliverTwice();
    assert.equal(data(await target.projects.getWorkspaceProject(1, 11, owner)).archivedAt, null);
    data(await addTask(target));
    data(await addMember(target));
});

test('보관을 놓친 탭의 소유권 이전은 수신 탭의 보관 상태와 제작 이력을 되돌리지 않는다', async t => {
    const { source, target } = await openWorkspaceTabs(t);
    const { signals, deliverTwice } = membershipSignals(t, target, owner.userId);
    data(await target.projects.updateWorkspaceProjectStatus(1, 11, 'UPLOADED', owner));
    const archived = data(await target.projects.setWorkspaceProjectArchived(1, 11, true, owner));
    signals.length = 0;
    const assigneeProjectMemberId = projectStore.getProjectMemberId(11, 104);
    data(await source.members.transferProjectOwnership(1, 11, assigneeProjectMemberId, owner));
    deliverTwice();

    const actual = data(await target.projects.getWorkspaceProject(1, 11, owner));
    assert.equal(actual.ownerWorkspaceMemberId, 104);
    assert.equal(actual.archivedAt, archived.archivedAt);
    assert.equal(actual.status, 'UPLOADED');
    assert.deepEqual(actual.statusHistory, archived.statusHistory);
    const task = await target.tasks.createProjectTask(1, 11, {
        taskTypeId: 1, assigneeProjectMemberId, workerAmount: '12345.00'
    }, owner);
    assert.equal(task.errorCode, 'TASK_MANAGEMENT_FORBIDDEN');
});

test('소유권 이전을 놓친 탭도 삭제를 반영하고 작업 생성을 차단한다', async t => {
    const { source, target } = await openWorkspaceTabs(t);
    const { signals, deliverTwice } = membershipSignals(t, target, owner.userId);
    data(await source.members.addProjectMembers(1, 15, { workspaceMemberIds: [103], permissionLevel: 'EDIT' }, owner));
    data(await source.members.transferProjectOwnership(1, 15, projectStore.getProjectMemberId(15, 103), owner));
    signals.length = 0;
    data(await source.projects.deleteWorkspaceProject(1, 15, owner));
    deliverTwice();

    const [deleted, task] = await Promise.all([
        target.projects.getWorkspaceProject(1, 15, owner),
        target.tasks.createProjectTask(1, 15, {
            taskTypeId: 1, assigneeProjectMemberId: projectStore.getProjectMemberId(15, 101), workerAmount: '12345.00'
        }, owner)
    ]);
    denied(deleted);
    assert.equal(task.errorCode, 'PROJECT_NOT_FOUND');
    assert.equal(target.workspaces.findActiveWorkspaceMemberByUserId(1, owner.userId).ownedProjectCount, 1);
});

test('첫 소유권 이전을 놓친 탭도 다음 이전의 이력을 한 번씩 복구하고 현 소유자의 제외를 거부한다', async t => {
    const { source, target } = await openWorkspaceTabs(t);
    const { signals, deliverTwice } = membershipSignals(t, target, owner.userId);
    const intermediateId = projectStore.getProjectMemberId(11, 104);
    data(await source.members.transferProjectOwnership(1, 11, intermediateId, owner));
    signals.length = 0;
    data(await source.members.addProjectMembers(1, 11, { workspaceMemberIds: [103], permissionLevel: 'EDIT' }, owner));
    data(await source.members.transferProjectOwnership(1, 11, projectStore.getProjectMemberId(11, 103), owner));
    deliverTwice();

    const removal = await target.workspaces.removeWorkspaceMember(1, 103, owner.userId, 'ADMIN');
    assert.equal(removal.errorCode, 'PROJECT_OWNERSHIP_TRANSFER_REQUIRED');
    assert.equal(data(await target.projects.getWorkspaceProject(1, 11, owner)).ownerWorkspaceMemberId, 103);
    const history = data(await target.members.getProjectMemberHistories(1, 11, intermediateId, owner));
    assert.deepEqual(history.filter(item => item.eventType.startsWith('OWNER_')).map(item => item.eventType),
        ['OWNER_RELEASED', 'OWNER_ASSIGNED']);
});

/** 새 탭에는 발행 시점의 storage 알림 없이 기존 탭의 복구 응답만 전달합니다. */
async function openLateWorkspaceTab(t, prepare) {
    const { source, target } = await openWorkspaceTabs(t);
    const { signals } = membershipSignals(t, target, owner.userId);
    window.BroadcastChannel = globalThis.BroadcastChannel;
    const close = [source.workspaces.subscribeMockWorkspaceMembershipChanges(owner.userId, () => {})];
    try {
        await prepare(source);
        signals.length = 0;
        const removed = [];
        const roles = [];
        close.push(target.workspaces.subscribeMockWorkspaceRoleChanges(owner.userId, (id, role) => roles.push([id, role])));
        close.push(target.workspaces.subscribeMockWorkspaceMembershipChanges(owner.userId, id => removed.push(id)));
        const task = await target.tasks.getProjectTask(1, 14, 141, owner);
        assert.deepEqual(signals, []);
        assert.equal(target.workspaces.findActiveWorkspaceMemberByUserId(2, owner.userId).workspaceRole, 'MEMBER');
        return { target, task, removed, roles };
    } finally {
        for (const unsubscribe of close) unsubscribe();
    }
}

/** 열린 문서별 잠금만 유지해 복구 응답을 기다리는 브라우저 경로를 검증합니다. */
function installTabLocks() {
    const held = new Set();
    window.navigator = { locks: {
        query: async () => ({ held: Array.from(held, name => ({ name })) }),
        request: async (name, run) => {
            held.add(name);
            try { return await run(); } finally { held.delete(name); }
        }
    } };
}

test('기존 탭의 역할 복구가 지연되면 새 탭의 초기 OWNER 권한을 사용하지 않고 목록을 기다린다', async t => {
    const { source, target } = await openWorkspaceTabs(t);
    membershipSignals(t, target, owner.userId);
    installTabLocks();
    const replies = [];
    window.BroadcastChannel = class extends BroadcastChannel {
        postMessage(message) {
            if (message.kind === 'REPLAY') replies.push(() => super.postMessage(message));
            else super.postMessage(message);
        }
    };
    const close = [source.workspaces.subscribeMockWorkspaceMembershipChanges(owner.userId, () => {})];
    try {
        data(await source.workspaces.updateWorkspaceMemberRole(1, 101, 'MEMBER', 24602, 'OWNER'));
        close.push(target.workspaces.subscribeMockWorkspaceMembershipChanges(owner.userId, () => {}));
        let loaded = false;
        const listing = target.teams.getWorkspaces(owner.userId).then(result => { loaded = true; return data(result); });
        denied(await target.tasks.getProjectTask(1, 14, 141, owner));
        assert.equal(loaded, false);
        assert.equal(replies.length, 1);
        replies[0]();
        assert.equal((await listing).find(team => team.workspaceId === 1).myRole, 'MEMBER');
        assert.equal(Object.hasOwn(data(await target.tasks.getProjectTask(1, 14, 141, owner)), 'workerAmount'), false);
    } finally {
        for (const unsubscribe of close) unsubscribe();
    }
});

test('강등 후 연 탭도 역할 변경 순서를 복구하고 VIEW에게 타인 금액과 관리자 변경을 허용하지 않는다', async t => {
    const { target, task, roles } = await openLateWorkspaceTab(t, async source => {
        for (const role of ['MEMBER', 'ADMIN', 'MEMBER']) {
            data(await source.workspaces.updateWorkspaceMemberRole(1, 101, role, 24602));
        }
    });
    assert.equal(target.workspaces.findActiveWorkspaceMemberByUserId(1, owner.userId).workspaceRole, 'MEMBER');
    assert.deepEqual(roles.at(-1), [1, 'MEMBER']);
    assert.equal(Object.hasOwn(data(task), 'workerAmount'), false);
    denied(await target.workspaces.updateWorkspaceMemberRole(1, 103, 'MEMBER', owner.userId));
});

const coOwner = { userId: 24602, userName: '윤공동', workspaceRole: 'OWNER' };
const returningOwner = {
    userId: owner.userId, name: owner.userName, email: 'test@test.com', roles: ['EDITOR'], profileSetupRequired: false
};

async function releaseOwnershipAndDepart(tab, status, deleteLast = false) {
    data(await tab.members.transferProjectOwnership(1, 11, 1100104, owner));
    if (deleteLast) data(await tab.projects.deleteWorkspaceProject(1, 15, owner));
    else {
        data(await tab.members.addProjectMembers(1, 15, { workspaceMemberIds: [104], permissionLevel: 'EDIT' }, owner));
        data(await tab.members.transferProjectOwnership(1, 15, 1500104, owner));
    }
    return data(status === 'REMOVED' ? await tab.workspaces.removeWorkspaceMember(1, 101, coOwner.userId, 'OWNER')
        : await tab.workspaces.leaveWorkspace(1, owner.userId));
}

/** 이탈 중 새 탭을 연 뒤 실제 storage 전달보다 재가입 복구 요청이 먼저 도착하는 순서를 재현합니다. */
async function rejoinInLateTab(t, prepare) {
    const { source, target } = await openWorkspaceTabs(t);
    membershipSignals(t, target, owner.userId);
    installTabLocks();
    window.BroadcastChannel = globalThis.BroadcastChannel;
    const close = [source.workspaces.subscribeMockWorkspaceMembershipChanges(owner.userId, () => {})];
    try {
        await prepare(source);
        close.push(target.workspaces.subscribeMockWorkspaceMembershipChanges(owner.userId, () => {}));
        const teams = () => target.teams.getWorkspaces(owner.userId).then(response => data(response).find(team => team.workspaceId === 1));
        assert.equal(await teams(), undefined);
        assert.equal(data(target.workspaces.activateMockWorkspaceMember(1, returningOwner)).ownedProjectCount, 0);
        assert.equal(target.workspaces.findActiveWorkspaceMemberByUserId(1, owner.userId), null);
        assert.equal((await teams()).myRole, 'MEMBER');
        return { source, target };
    } finally {
        for (const unsubscribe of close) unsubscribe();
    }
}

test('이탈 전 그룹을 해제한 관리자가 새 탭에서 재가입해도 이전 역할이나 그룹을 근거로 대표를 변경할 수 없다', async t => {
    const { source, target } = await rejoinInLateTab(t, async tab => {
        data(await tab.groups.removeProjectFromProjectGroup(1, owner.userId, 1, 11, { confirmContentPerformanceMove: true }));
        await releaseOwnershipAndDepart(tab, 'REMOVED');
        data(await tab.groups.updateWorkspaceProjectGroup(1, coOwner.userId, 1, { name: '남은 프로젝트 그룹', status: 'ACTIVE' }));
    });
    for (const tab of [source, target]) {
        denied(await tab.projects.getWorkspaceProject(1, 11, owner));
        data(await tab.projects.setWorkspaceProjectArchived(1, 12, false, coOwner));
        for (const id of [11, 12]) {
            data(await tab.members.addProjectMembers(1, id, { workspaceMemberIds: [101], permissionLevel: 'EDIT' }, coOwner));
        }
        assert.equal(data(await tab.projects.getWorkspaceProject(1, 11, coOwner)).projectGroupId, null);
        assert.equal(data(await tab.projects.getWorkspaceProject(1, 12, coOwner)).projectGroupName, '남은 프로젝트 그룹');
        assert.deepEqual(tab.youtube.readPrimaryProjectCandidates(1, 11, 101, owner), []);
        const change = await tab.youtube.changeVideoContentPrimaryProject(1, 11, 101, {
            newPrimaryProjectId: 12, expectedVersion: 0, changeReasonType: 'MERGED'
        }, owner);
        assert.equal(change.errorCode, 'PRIMARY_PROJECT_GROUP_PERMISSION_REQUIRED');
    }
});

for (const action of ['보관', '삭제']) {
    test(`이탈 후 다른 관리자가 새 대표를 ${action}하면 재가입한 탭에서도 재참여와 작업 생성을 거부한다`, async t => {
        const { source, target } = await rejoinInLateTab(t, async tab => {
            data(await tab.projects.setWorkspaceProjectArchived(1, 12, false, owner));
            data(await tab.projects.deleteWorkspaceProject(1, 11, owner, {
                primaryProjectReassignments: [{ videoContentId: 101, newPrimaryProjectId: 12 }]
            }));
            data(await tab.projects.deleteWorkspaceProject(1, 15, owner));
            if (action === '보관') {
                data(await tab.workspaces.leaveWorkspace(1, owner.userId));
                data(await tab.projects.setWorkspaceProjectArchived(1, 12, true, coOwner));
            } else {
                data(await tab.workspaces.removeWorkspaceMember(1, 101, coOwner.userId, 'OWNER'));
                data(await tab.projects.deleteWorkspaceProject(1, 12, coOwner));
            }
        });
        for (const tab of [source, target]) {
            const result = await tab.projects.getWorkspaceProject(1, 12, coOwner);
            if (action === '보관') {
                const project = data(result);
                assert.ok(project.archivedAt);
                assert.equal(project.videoContents[0].primaryProjectHistory.length, 2);
            } else assert.equal(result.errorCode, 'PROJECT_NOT_FOUND');
            denied(await tab.members.addProjectMembers(1, 12, { workspaceMemberIds: [101], permissionLevel: 'EDIT' }, coOwner));
            denied(await tab.tasks.createProjectTask(1, 12, {
                taskTypeId: 1, assigneeProjectMemberId: projectStore.getProjectMemberId(12, 104), workerAmount: '12345.00'
            }, coOwner));
        }
    });
}

for (const status of ['REMOVED', 'LEFT']) {
    for (const action of ['보관', '삭제']) {
        test(`대표 이전 뒤 새 대표를 ${action}하면 이탈(${status}) 후 연 탭의 재가입으로 다시 활성화되지 않는다`, async t => {
            const { target } = await openLateWorkspaceTab(t, async source => {
                data(await source.projects.setWorkspaceProjectArchived(1, 12, false, owner));
                data(await source.projects.deleteWorkspaceProject(1, 11, owner, {
                    primaryProjectReassignments: [{ videoContentId: 101, newPrimaryProjectId: 12 }]
                }));
                if (action === '보관') data(await source.projects.setWorkspaceProjectArchived(1, 12, true, owner));
                else data(await source.projects.deleteWorkspaceProject(1, 12, owner));
                data(await source.projects.deleteWorkspaceProject(1, 15, owner));
                if (status === 'REMOVED') data(await source.workspaces.removeWorkspaceMember(1, 101, coOwner.userId, 'OWNER'));
                else data(await source.workspaces.leaveWorkspace(1, owner.userId));
            });
            assert.equal(data(target.workspaces.activateMockWorkspaceMember(1, returningOwner)).ownedProjectCount, 0);
            const result = await target.projects.getWorkspaceProject(1, 12, coOwner);
            if (action === '보관') {
                const project = data(result);
                assert.ok(project.archivedAt);
                assert.equal(project.videoContents[0].primaryProjectId, 12);
                assert.equal(project.videoContents[0].primaryProjectHistory.length, 2);
            } else assert.equal(result.errorCode, 'PROJECT_NOT_FOUND');
            denied(await target.members.addProjectMembers(1, 12, { workspaceMemberIds: [101], permissionLevel: 'EDIT' }, coOwner));
            denied(await target.tasks.createProjectTask(1, 12, {
                taskTypeId: 1, assigneeProjectMemberId: projectStore.getProjectMemberId(12, 104), workerAmount: '12345.00'
            }, coOwner));
            data(await target.workspaces.leaveWorkspace(1, owner.userId));
        });
    }

    test(`보관 해제 직후 대표를 이전하고 삭제한 프로젝트는 이탈(${status}) 후 연 탭의 재가입과 재탈퇴를 막지 않는다`, async t => {
        const { target, task } = await openLateWorkspaceTab(t, async source => {
            data(await source.projects.setWorkspaceProjectArchived(1, 12, false, owner));
            data(await source.projects.deleteWorkspaceProject(1, 11, owner, {
                primaryProjectReassignments: [{ videoContentId: 101, newPrimaryProjectId: 12 }]
            }));
            data(await source.members.addProjectMembers(1, 15, { workspaceMemberIds: [104], permissionLevel: 'EDIT' }, owner));
            data(await source.members.transferProjectOwnership(1, 15, 1500104, owner));
            if (status === 'REMOVED') data(await source.workspaces.removeWorkspaceMember(1, 101, coOwner.userId, 'OWNER'));
            else data(await source.workspaces.leaveWorkspace(1, owner.userId));
        });
        denied(task);
        assert.equal((await target.projects.getWorkspaceProject(1, 11, coOwner)).errorCode, 'PROJECT_NOT_FOUND');
        const replacement = data(await target.projects.getWorkspaceProject(1, 12, coOwner));
        assert.equal(replacement.archivedAt, null);
        const video = replacement.videoContents[0];
        assert.equal(video.primaryProjectId, 12);
        assert.equal(video.version, 1);
        assert.deepEqual(video.primaryProjectHistory.map(item => item.toProjectId), [11, 12]);
        assert.equal(data(target.workspaces.activateMockWorkspaceMember(1, returningOwner)).ownedProjectCount, 0);
        denied(await target.projects.getWorkspaceProject(1, 12, owner));
        data(await target.workspaces.leaveWorkspace(1, owner.userId));
    });

    test(`제작팀 접근 상실(${status}) 뒤 연 탭은 해당 팀 작업과 프로젝트를 조회할 수 없다`, async t => {
        const { target, task, removed } = await openLateWorkspaceTab(t, source => releaseOwnershipAndDepart(source, status));
        assert.deepEqual(removed, [1]);
        assert.equal(target.workspaces.readWorkspaceMembers(1).find(item => item.workspaceMemberId === 101).status, status);
        denied(task);
        denied(await target.projects.getWorkspaceProject(1, 11, owner));
        const rejoined = data(target.workspaces.activateMockWorkspaceMember(1, returningOwner));
        assert.equal(rejoined.ownedProjectCount, 0);
        await checkTransferredProjects(target, [11, 15]);
        data(await target.members.addProjectMembers(1, 11, { workspaceMemberIds: [101], permissionLevel: 'VIEW' }, coOwner));
        data(await target.workspaces.leaveWorkspace(1, owner.userId));
    });

    test(`재가입(${status}) 뒤 연 탭은 MEMBER로 복구하고 재추가한 VIEW 외에는 이전 프로젝트 권한이 없다`, async t => {
        const { target, task, removed } = await openLateWorkspaceTab(t, async source => {
            const former = await releaseOwnershipAndDepart(source, status, true);
            assert.equal(data(source.workspaces.activateMockWorkspaceMember(1, returningOwner)).joinedAt, former.joinedAt);
            data(await source.members.addProjectMembers(1, 14, { workspaceMemberIds: [101], permissionLevel: 'VIEW' }, coOwner));
        });
        assert.deepEqual(removed, []);
        const member = target.workspaces.findActiveWorkspaceMemberByUserId(1, owner.userId);
        assert.equal(member?.workspaceRole, 'MEMBER');
        assert.equal(member.ownedProjectCount, 0);
        assert.equal(Object.hasOwn(data(task), 'workerAmount'), false);
        denied(await target.projects.getWorkspaceProject(1, 11, owner));
        denied(await target.projects.getWorkspaceProject(1, 15, coOwner));
        denied(await target.workspaces.updateWorkspaceMemberRole(1, 103, 'MEMBER', owner.userId));
    });
}

test('탈퇴 직후 늦게 발행된 선택 해제는 이후 재가입을 막거나 재수신 시 새 권한을 지우지 않는다', async t => {
    const { source, target } = await openWorkspaceTabs(t);
    const { signals, deliverTwice } = membershipSignals(t, target, owner.userId);
    const former = data(await source.workspaces.leaveWorkspace(2, owner.userId));
    const invalidatedAt = Date.parse(former.leftAt) + 1;
    target.workspaces.invalidateMockWorkspaceMembership(2, owner.userId, [], invalidatedAt);
    await new Promise(resolve => setTimeout(resolve, 10));
    data(source.workspaces.activateMockWorkspaceMember(2, returningOwner));
    const earlierJoin = [...signals];
    deliverTwice();
    assert.equal(target.workspaces.invalidateMockWorkspaceMembership(2, owner.userId, [], invalidatedAt), false);
    assert.equal(target.workspaces.findActiveWorkspaceMemberByUserId(2, owner.userId)?.workspaceRole, 'MEMBER');
    denied(await target.projects.getWorkspaceProject(2, 32, owner));
    data(await target.workspaces.leaveWorkspace(2, owner.userId));
    signals.push(...earlierJoin);
    deliverTwice();
    assert.equal(target.workspaces.findActiveWorkspaceMemberByUserId(2, owner.userId), null);
});

test('재가입 신호 저장 실패 시 기존 제외 상태를 유지하고 재시도 후 과거 신호가 최신 역할을 덮지 않는다', async t => {
    const { source, target } = await openWorkspaceTabs(t);
    const { signals, deliverTwice } = membershipSignals(t, target, owner.userId);
    await releaseOwnershipAndDepart(source, 'REMOVED');
    deliverTwice();
    const storage = window.localStorage;
    window.localStorage = { setItem() { throw Error('저장 실패'); } };
    denied(source.workspaces.activateMockWorkspaceMember(1, returningOwner));
    assert.equal(source.workspaces.findActiveWorkspaceMemberByUserId(1, owner.userId), null);
    window.localStorage = storage;
    data(source.workspaces.activateMockWorkspaceMember(1, returningOwner));
    const old = [...signals];
    deliverTwice();
    denied(await target.tasks.getProjectTask(1, 14, 141, owner));
    data(await source.workspaces.updateWorkspaceMemberRole(1, 101, 'ADMIN', coOwner.userId));
    signals.push(...old);
    deliverTwice();
    assert.equal(target.workspaces.findActiveWorkspaceMemberByUserId(1, owner.userId).workspaceRole, 'ADMIN');
});

test('늦게 연 탭은 앞선 소유권 이전을 복구한 뒤 다음 소유자에게 이전하고 두 탭 모두 새 소유자의 제외를 거부한다', async t => {
    const { source, target } = await openWorkspaceTabs(t);
    const { signals } = membershipSignals(t, target, owner.userId);
    window.BroadcastChannel = globalThis.BroadcastChannel;
    window.navigator = globalThis.navigator;
    const first = source.workspaces.subscribeMockWorkspaceMembershipChanges(owner.userId, () => {});
    let second;
    try {
        const intermediateId = projectStore.getProjectMemberId(11, 104);
        data(await source.members.transferProjectOwnership(1, 11, intermediateId, owner));
        signals.length = 0;
        // 새 탭은 첫 이전의 storage 이벤트를 받지 못하므로 기존 탭의 응답으로 이전 순서를 복원해야 합니다.
        second = target.workspaces.subscribeMockWorkspaceMembershipChanges(owner.userId, () => {});
        data(await target.members.addProjectMembers(1, 11, { workspaceMemberIds: [103], permissionLevel: 'EDIT' }, owner));
        assert.equal(data(await target.projects.getWorkspaceProject(1, 11, owner)).ownerWorkspaceMemberId, 104);
        data(await target.members.transferProjectOwnership(1, 11, projectStore.getProjectMemberId(11, 103), owner));
        for (const signal of signals.splice(0)) {
            window.dispatchEvent(Object.assign(new Event('storage'), signal));
        }
        await Promise.all([source, target].map(async tab => {
            assert.equal(data(await tab.projects.getWorkspaceProject(1, 11, owner)).ownerWorkspaceMemberId, 103);
            const history = data(await tab.members.getProjectMemberHistories(1, 11, intermediateId, owner));
            assert.deepEqual(history.filter(item => item.eventType.startsWith('OWNER_')).map(item => item.eventType),
                ['OWNER_RELEASED', 'OWNER_ASSIGNED']);
            const removal = await tab.workspaces.removeWorkspaceMember(1, 103, owner.userId, 'ADMIN');
            assert.equal(removal.errorCode, 'PROJECT_OWNERSHIP_TRANSFER_REQUIRED');
        }));
    } finally {
        second?.();
        first();
    }
});

test('생성 알림을 놓친 탭에서 최초 소유자에게 되돌리면 두 탭 모두 직전 소유자를 제외할 수 있다', async t => {
    const { source, target } = await openWorkspaceTabs(t);
    const { signals, deliverTwice } = membershipSignals(t, target, owner.userId);
    const { projectId } = data(await source.projects.createWorkspaceProject(1, {
        title: '소유권 반환', channelId: 1, videoType: 'LONG', status: 'EDITING'
    }, owner));
    signals.length = 0;
    data(await source.members.addProjectMembers(1, projectId, { workspaceMemberIds: [103], permissionLevel: 'EDIT' }, owner));
    data(await source.members.transferProjectOwnership(1, projectId, projectStore.getProjectMemberId(projectId, 103), owner));
    deliverTwice();
    const formerId = projectStore.getProjectMemberId(projectId, 101);
    data(await target.members.transferProjectOwnership(1, projectId, formerId, owner));
    deliverTwice(source);
    data(await target.workspaces.removeWorkspaceMember(1, 103, owner.userId, 'ADMIN'));
    deliverTwice(source);

    await Promise.all([source, target].map(async tab => {
        assert.equal(data(await tab.projects.getWorkspaceProject(1, projectId, owner)).ownerWorkspaceMemberId, 101);
        assert.equal(tab.workspaces.readWorkspaceMembers(1).find(item => item.workspaceMemberId === 103).status, 'REMOVED');
    }));
    const history = data(await source.members.getProjectMemberHistories(1, projectId, formerId, owner));
    assert.deepEqual(history.map(item => item.eventType), ['OWNER_ASSIGNED', 'OWNER_RELEASED', 'JOINED']);
});

for (const shared of [true, false]) {
    const label = shared ? '양쪽 탭에' : '송신 탭에만';
    test(`${label} 영상이 공유된 대표 프로젝트 삭제 시 양쪽의 새 대표·버전·이력과 집계를 한 번만 갱신한다`, async t => {
        const { source, target } = await openWorkspaceTabs(t);
        const linkedTabs = shared ? [source, target] : [source];
        await Promise.all(linkedTabs.map(async tab => {
            data(await tab.youtube.connectVideoContentProject(1, 11, 101, 15, 0, owner));
        }));
        const { deliverTwice } = membershipSignals(t, target, owner.userId);
        data(await source.projects.deleteWorkspaceProject(1, 11, owner, {
            primaryProjectReassignments: [{ videoContentId: 101, newPrimaryProjectId: 15 }],
            confirmContentPerformanceMove: true
        }));
        deliverTwice();
        const histories = await Promise.all([source, target].map(async tab => {
            const [deleted, remaining, analytics] = await Promise.all([
                tab.projects.getWorkspaceProject(1, 11, owner),
                tab.projects.getWorkspaceProject(1, 15, owner),
                tab.analytics.getWorkspaceAnalytics(1, owner.userId, { scopeType: 'PROJECT', projectId: 15 })
            ]);
            denied(deleted);
            const videos = data(remaining).videoContents.filter(item => item.videoContentId === 101);
            assert.equal(videos.length, 1);
            const [video] = videos;
            assert.equal(video.primaryProjectId, 15);
            assert.equal(video.version, 2);
            assert.equal(video.primaryProjectHistory.length, 2);
            assert.equal(data(analytics).contentMetrics.cumulative.viewCount, 170000);
            assert.equal(analytics.data.publicationSync.length, 3);
            return video.primaryProjectHistory;
        }));
        assert.deepEqual(histories[1], histories[0]);
    });
}

test('두 탭에서 프로젝트 생성이 제외보다 먼저 잠금을 얻으면 새 프로젝트 소유자의 제외를 거부한다', async t => {
    const { source, target } = await openWorkspaceTabs(t);
    const { deliverTwice, signals } = membershipSignals(t, target, owner.userId);
    window.navigator = globalThis.navigator;
    const creation = source.projects.createWorkspaceProject(1, {
        title: '제외 직전 생성', channelId: 1, videoType: 'LONG', status: 'EDITING'
    }, admin);
    const removal = target.workspaces.removeWorkspaceMember(1, 103, owner.userId, 'ADMIN');
    data(await creation);
    deliverTwice();
    assert.equal((await removal).errorCode, 'PROJECT_OWNERSHIP_TRANSFER_REQUIRED');
    assert.deepEqual(signals, []);
    assert.equal(target.workspaces.findActiveWorkspaceMemberByUserId(1, admin.userId).ownedProjectCount, 1);
});

test('두 탭에서 멤버 제외가 프로젝트 생성보다 먼저 잠금을 얻으면 생성 요청을 거부한다', async t => {
    const { source, target } = await openWorkspaceTabs(t);
    const { deliverTwice, signals } = membershipSignals(t, target, owner.userId);
    window.navigator = globalThis.navigator;
    const removal = source.workspaces.removeWorkspaceMember(1, 103, owner.userId, 'ADMIN');
    const creation = target.projects.createWorkspaceProject(1, {
        title: '제외 중 생성', channelId: 1, videoType: 'LONG', status: 'EDITING'
    }, admin);
    data(await removal);
    deliverTwice();
    assert.equal((await creation).errorCode, 'FORBIDDEN_WORKSPACE_ACCESS');
    assert.deepEqual(signals, []);
    assert.equal(data(await target.projects.getWorkspaceProjects(1, { keyword: '제외 중 생성' }, owner)).totalCount, 0);
});

test('생성·삭제 신호를 저장하지 못하면 원래 프로젝트 목록과 소유 건수를 유지한다', async t => {
    const { source, target } = await openWorkspaceTabs(t);
    const { signals } = membershipSignals(t, target, owner.userId);
    const list = async () => data(await source.projects.getWorkspaceProjects(1, {}, owner));
    const before = await list();
    t.mock.method(window.localStorage, 'setItem', () => { throw new Error('Storage full'); });
    const creation = await source.projects.createWorkspaceProject(1, {
        title: '생성 실패 확인', channelId: 1, videoType: 'LONG', status: 'EDITING'
    }, owner);
    assert.equal(creation.errorCode, 'INTERNAL_SERVER_ERROR');
    const deletion = await source.projects.deleteWorkspaceProject(1, 15, owner);
    assert.equal(deletion.errorCode, 'INTERNAL_SERVER_ERROR');
    assert.deepEqual(signals, []);
    assert.deepEqual(await list(), before);
    assert.equal(source.workspaces.findActiveWorkspaceMemberByUserId(1, owner.userId).ownedProjectCount, 2);
});

test('두 탭에서 제외와 이전을 동시에 요청하면 먼저 잠금을 획득한 제외만 적용된다', async t => {
    const { source, target } = await openWorkspaceTabs(t);
    const projectMemberId = projectStore.getProjectMemberId(15, 103);
    data(await target.members.addProjectMembers(1, 15, { workspaceMemberIds: [103], permissionLevel: 'EDIT' }, owner));
    const { deliverTwice } = membershipSignals(t, target, owner.userId);
    window.navigator = globalThis.navigator;
    // 제외의 응답 지연이 더 길어도 나중에 시작한 이전이 앞서면 안 됩니다.
    const removal = source.workspaces.removeWorkspaceMember(1, 103, owner.userId, 'ADMIN');
    const transfer = target.members.transferProjectOwnership(1, 15, projectMemberId, owner);
    data(await removal);
    deliverTwice();
    assert.equal((await transfer).errorCode, 'PROJECT_MEMBER_STATE_CHANGED');
    assert.equal(target.workspaces.findActiveWorkspaceMemberByUserId(1, admin.userId), null);
    assert.equal(target.workspaces.findActiveWorkspaceMemberByUserId(1, owner.userId).ownedProjectCount, 2);
});

test('소유권 이전을 이미 수신한 탭도 이전 소유자가 탈퇴할 때 같은 프로젝트의 논리 삭제를 반영한다', async t => {
    const { source, target, leaveAndRejoin } = await openWorkspaceTabs(t);
    const { deliverTwice } = membershipSignals(t, target, owner.userId);
    data(await source.members.addProjectMembers(1, 15, { workspaceMemberIds: [104], permissionLevel: 'EDIT' }, owner));
    for (const id of [11, 15]) {
        data(await source.members.transferProjectOwnership(1, id, projectStore.getProjectMemberId(id, 104), owner));
    }
    deliverTwice();
    assert.equal(target.workspaces.findActiveWorkspaceMemberByUserId(1, member.userId).ownedProjectCount, 3);
    data(await source.projects.deleteWorkspaceProject(1, 15, owner));
    await leaveAndRejoin();
    denied(await target.projects.getWorkspaceProject(1, 15, admin));
    assert.equal(target.workspaces.findActiveWorkspaceMemberByUserId(1, member.userId).ownedProjectCount, 2);
});

test('동기화 신호 발행에 실패하면 소유권 이전과 멤버 제외 모두 참여 상태와 이력을 보존한다', async t => {
    const { source, target } = await openWorkspaceTabs(t);
    const projectMemberId = projectStore.getProjectMemberId(15, 103);
    data(await source.members.addProjectMembers(1, 15, { workspaceMemberIds: [103], permissionLevel: 'EDIT' }, owner));
    const { signals } = membershipSignals(t, target, admin.userId);
    const readMembership = async () => (await Promise.all([
        source.members.getProjectMembers(1, 15, owner),
        source.members.getProjectMemberHistories(1, 15, projectMemberId, owner)
    ])).map(data);
    const before = await readMembership();
    t.mock.method(window.localStorage, 'setItem', () => { throw new Error('Storage full'); });
    const transfer = await source.members.transferProjectOwnership(1, 15, projectMemberId, owner);
    assert.equal(transfer.errorCode, 'INTERNAL_SERVER_ERROR');
    const removal = await source.workspaces.removeWorkspaceMember(1, 103, owner.userId, 'ADMIN');
    assert.equal(removal.errorCode, 'INTERNAL_SERVER_ERROR');
    assert.deepEqual(signals, []);
    assert.equal(source.workspaces.findActiveWorkspaceMemberByUserId(1, admin.userId).workspaceMemberId, 103);
    assert.deepEqual(await readMembership(), before);
});

test('제외된 본인에게 한 번만 알리고 재가입 후 뒤늦게 도착한 이전 제외 신호는 무시한다', async t => {
    const { source, target } = await openWorkspaceTabs(t);
    const { signals, removed, deliverTwice } = membershipSignals(t, target, admin.userId);
    const former = data(await source.workspaces.removeWorkspaceMember(1, 103, owner.userId, 'ADMIN'));
    const delayed = [...signals];
    deliverTwice();
    assert.deepEqual(removed, [1]);
    const rejoined = data(target.workspaces.activateMockWorkspaceMember(1, {
        userId: admin.userId, name: admin.userName, email: 'admin@yms.test', roles: ['VIDEOGRAPHER'], profileSetupRequired: false
    }));
    assert.equal(rejoined.joinedAt, former.joinedAt);
    signals.push(...delayed);
    deliverTwice();
    assert.deepEqual(removed, [1]);
    assert.equal(target.workspaces.findActiveWorkspaceMemberByUserId(1, admin.userId).workspaceMemberId, 103);
});

async function checkTransferredProjects(target, projectIds) {
    // 새 소유자가 원래 소유하던 14번 프로젝트도 집계에 남습니다.
    assert.equal(target.workspaces.readWorkspaceMembers(1).find(item => item.workspaceMemberId === 104).ownedProjectCount, 1 + projectIds.length);
    await Promise.all(projectIds.map(async id => {
        const [detail, membership, candidates] = await Promise.all([
            target.projects.getWorkspaceProject(1, id, owner),
            target.members.getProjectMembers(1, id, member),
            target.members.getProjectMemberCandidates(1, id, admin)
        ]);
        denied(detail);
        const list = data(membership);
        assert.equal(list.canManage, true);
        assert.deepEqual(list.activeMembers.filter(item => item.isOwner).map(item => [item.workspaceMemberId, item.permission]), [[104, 'EDIT']]);
        const former = list.inactiveMembers.find(item => item.workspaceMemberId === 101);
        assert.equal(former.isOwner, false);
        const history = data(await target.members.getProjectMemberHistories(1, id, former.projectMemberId, member));
        for (const type of ['LEFT', 'OWNER_RELEASED']) assert.equal(history.filter(item => item.eventType === type).length, 1);
        assert.ok(data(candidates).some(item => item.workspaceMemberId === 101 && item.rejoining));
    }));
}

test('다른 탭에서 소유권 이전 후 탈퇴하면 재가입해도 이전 소유권 없이 재참여와 재탈퇴가 가능하다', async t => {
    const { source, target, leaveAndRejoin } = await openWorkspaceTabs(t);
    // 11은 중간 소유자가 다시 참여 종료되고, 15는 권한 변경과 소유권 이전의 처리자가 다릅니다.
    const intermediateId = projectStore.getProjectMemberId(11, 103);
    data(await source.members.addProjectMembers(1, 11, { workspaceMemberIds: [103], permissionLevel: 'EDIT' }, owner));
    data(await source.members.transferProjectOwnership(1, 11, intermediateId, owner));
    data(await source.members.transferProjectOwnership(1, 11, projectStore.getProjectMemberId(11, 104), admin));
    data(await source.members.removeProjectMember(1, 11, intermediateId, owner));
    const newOwnerId = projectStore.getProjectMemberId(15, 104);
    data(await source.members.addProjectMembers(1, 15, { workspaceMemberIds: [104], permissionLevel: 'VIEW' }, admin));
    data(await source.members.updateProjectMemberPermission(1, 15, newOwnerId, 'EDIT', admin));
    data(await source.members.transferProjectOwnership(1, 15, newOwnerId, owner));
    const originalHistory = data(await source.members.getProjectMemberHistories(1, 15, newOwnerId, member));

    await leaveAndRejoin();
    await checkTransferredProjects(target, [11, 15]);
    const intermediate = data(await target.members.getProjectMembers(1, 11, member));
    assert.ok(intermediate.inactiveMembers.some(item => item.projectMemberId === intermediateId));
    const receivedHistory = data(await target.members.getProjectMemberHistories(1, 15, newOwnerId, member));
    const entries = history => history.map(({ eventType, fromPermission, toPermission, changedByName, changedAt }) =>
        ({ eventType, fromPermission, toPermission, changedByName, changedAt }));
    assert.deepEqual(entries(receivedHistory), entries(originalHistory));
    data(await target.members.addProjectMembers(1, 15, { workspaceMemberIds: [101], permissionLevel: 'VIEW' }, admin));
    assert.equal(data(await target.members.getProjectMembers(1, 15, owner)).canManage, false);
    data(await target.workspaces.leaveWorkspace(1, owner.userId));
    denied(await target.projects.getWorkspaceProject(1, 15, owner));
});

test('다른 탭에서 소유권 이전과 논리 삭제 후 탈퇴하면 삭제한 프로젝트의 비용은 유지되고 재탈퇴가 가능하다', async t => {
    const { source, target, leaveAndRejoin } = await openWorkspaceTabs(t);
    const expense = data(await target.finance.createFinancialEntry(1, admin.userId, 'EXPENSE', {
        scopeType: 'PROJECT', projectId: 15, entryType: 'STUDIO', amount: '12000.00', occurredOn: '2026-10-31'
    }));
    data(await source.members.transferProjectOwnership(1, 11, projectStore.getProjectMemberId(11, 104), owner));
    data(await source.projects.deleteWorkspaceProject(1, 15, owner));

    await leaveAndRejoin();
    await checkTransferredProjects(target, [11]);
    denied(await target.projects.getWorkspaceProject(1, 15, admin));
    const list = data(await target.projects.getWorkspaceProjects(1, {}, admin));
    assert.ok(!list.items.some(item => item.projectId === 15));
    const entries = data(await target.finance.listFinancialEntries(1, admin.userId, 'EXPENSE', { projectId: 15 }));
    assert.deepEqual(entries.items, [{ ...expense, targetDeleted: true, targetName: `삭제된 프로젝트 · ${expense.targetName}` }]);
    data(await target.workspaces.leaveWorkspace(1, owner.userId));
});

test('수신 탭에 VIEW로 남은 새 소유자는 탈퇴 동기화 후 EDIT 소유자가 되고 이전 소유자는 재탈퇴할 수 있다', async t => {
    const { source, target, leaveAndRejoin } = await openWorkspaceTabs(t);
    const newOwnerId = projectStore.getProjectMemberId(11, 104);
    data(await target.members.updateProjectMemberPermission(1, 11, newOwnerId, 'VIEW', owner));
    data(await source.members.transferProjectOwnership(1, 11, newOwnerId, owner));
    data(await source.members.addProjectMembers(1, 15, { workspaceMemberIds: [104], permissionLevel: 'EDIT' }, owner));
    data(await source.members.transferProjectOwnership(1, 15, projectStore.getProjectMemberId(15, 104), owner));
    // 11은 이전 전, 15는 이전 후 탈퇴 알림이 도착하기 전 수신 탭에서 권한을 변경합니다.
    data(await target.members.addProjectMembers(1, 15, { workspaceMemberIds: [104], permissionLevel: 'EDIT' }, owner));
    data(await target.members.updateProjectMemberPermission(1, 15, projectStore.getProjectMemberId(15, 104), 'VIEW', owner));

    await leaveAndRejoin();
    await checkTransferredProjects(target, [11, 15]);
    for (const id of [11, 15]) {
        const history = data(await target.members.getProjectMemberHistories(1, id, projectStore.getProjectMemberId(id, 104), member));
        assert.deepEqual(history.filter(item => item.eventType === 'PERMISSION_CHANGED')
            .map(item => [item.fromPermission, item.toPermission, item.changeSource]), [
            ['VIEW', 'EDIT', 'SYSTEM'],
            ['EDIT', 'VIEW', 'PROJECT_MEMBER_MANAGEMENT']
        ]);
        assert.deepEqual(history.filter(item => item.eventType === 'OWNER_ASSIGNED').map(item => item.changedByName), [owner.userName]);
    }
    data(await target.workspaces.leaveWorkspace(1, owner.userId));
});

async function assignAndChangeAmount(projectId, actor, assigneeProjectMemberId, amount) {
    const input = { taskTypeId: 1, assigneeProjectMemberId, workerAmount: '100.00' };
    const created = data(await tasks.createProjectTask(1, projectId, input, member)).task;
    const update = { ...input, content: '금액 변경', workerAmount: amount, expectedVersion: created.version };
    const task = data(await tasks.updateProjectTask(1, projectId, created.taskId, update, actor)).task;
    assert.equal(task.assigneeUserId, actor.userId);
    assert.equal(task.workerAmount, amount);
    assert.equal(task.status, 'WAITING');
    assert.equal(task.settled, false);
    return task;
}

async function checkAmounts(projectId, actor, assigned, archived, viewOnly) {
    const project = data(await projects.getWorkspaceProject(1, projectId, actor));
    assert.equal(Boolean(project.archivedAt), archived);
    for (const field of totals) assert.equal(Object.hasOwn(project, field), actor.workspaceRole !== 'MEMBER', field);
    const page = data(await tasks.getProjectTasks(1, projectId, {}, actor));
    assert.equal(page.totalCount, assigned.length);
    await Promise.all(assigned.map(async original => {
        const [detail, histories] = await Promise.all([
            tasks.getProjectTask(1, projectId, original.taskId, actor),
            tasks.getProjectTaskHistories(1, projectId, original.taskId, actor)
        ]);
        const task = data(detail);
        assert.deepEqual(page.items.find(item => item.taskId === task.taskId), task);
        assert.equal(task.canEdit, !archived && !viewOnly);
        assert.equal(task.canDelete, !archived && !viewOnly);
        if (archived || viewOnly) assert.equal(task.canChangeStatus, false);
        const changes = data(histories).find(item => item.eventType === 'UPDATED').changedFields;
        assert.ok(changes.some(item => item.field === 'content'));
        const amount = changes.find(item => item.field === 'workerAmount');
        if (viewOnly && actor.userId !== original.assigneeUserId) {
            assert.equal(Object.hasOwn(task, 'workerAmount'), false);
            assert.equal(amount, undefined);
        } else {
            assert.equal(task.workerAmount, original.workerAmount);
            assert.equal(amount.previousValue, '100.00');
            assert.equal(amount.nextValue, original.workerAmount);
        }
    }));
}

test('archiving prevents edits without changing task or history amount visibility after EDIT becomes VIEW', async () => {
    const { projectId } = data(await projects.createWorkspaceProject(1, {
        title: '보관 전후 작업 금액', channelId: 1, videoType: 'LONG', status: 'EDITING'
    }, member));
    const editor = addMember(87001, '편집 담당자');
    const viewer = addMember(87002, '열람 담당자');
    const { activeMembers } = data(await members.addProjectMembers(1, projectId, {
        workspaceMemberIds: [editor.workspaceMemberId, viewer.workspaceMemberId], permissionLevel: 'EDIT'
    }, member));
    const participantId = actor => activeMembers.find(item => item.userId === actor.userId).projectMemberId;
    const first = await assignAndChangeAmount(projectId, editor, participantId(editor), '200.00');
    const second = await assignAndChangeAmount(projectId, viewer, participantId(viewer), '300.00');
    const input = { taskTypeId: first.taskTypeId, assigneeProjectMemberId: first.assigneeProjectMemberId, workerAmount: '400.00' };
    const extra = data(await tasks.createProjectTask(1, projectId, input, editor)).task;
    const deleted = data(await tasks.deleteProjectTask(1, projectId, extra.taskId, { expectedVersion: extra.version }, editor));
    assert.equal(deleted.canRestore, true);
    data(await members.updateProjectMemberPermission(1, projectId, participantId(viewer), 'VIEW', member));
    data(await projects.updateWorkspaceProjectStatus(1, projectId, 'UPLOADED', member));

    const actors = [owner, admin, member, editor, viewer];
    const verify = archived => Promise.all(actors.map(actor =>
        checkAmounts(projectId, actor, [first, second], archived, actor === viewer)
    ));
    await verify(false);
    data(await projects.setWorkspaceProjectArchived(1, projectId, true, member));
    await verify(true);

    const before = snapshot(1, projectId);
    const version = { expectedVersion: first.version };
    denied(await tasks.updateProjectTask(1, projectId, first.taskId, { ...input, ...version }, editor));
    denied(await tasks.createProjectTask(1, projectId, input, owner));
    denied(await tasks.deleteProjectTask(1, projectId, first.taskId, version, member));
    denied(await tasks.changeProjectTaskStatus(1, projectId, first.taskId, { ...version, status: 'PROGRESS' }, admin));
    denied(await tasks.restoreProjectTask(1, projectId, deleted.taskId, { expectedVersion: deleted.version }, editor));
    assert.deepEqual(snapshot(1, projectId), before);
});
