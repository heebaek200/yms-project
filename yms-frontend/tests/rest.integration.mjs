import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import axios from 'axios';
import { createServer } from 'vite';

// ProjectApiTest가 생성한 테스트 전용 서버와 두 계정만 사용한다.
const port = Number(process.argv[2]);
assert.ok(Number.isInteger(port) && port > 0 && port <= 65535);
const [owner, worker] = readFileSync(0, 'utf8').trim().split(/\r?\n/).map(line => {
    const [id, accessToken] = line.split(' ');
    return { userId: Number(id), sessionContext: id, accessToken };
});
globalThis.window = new EventTarget();
globalThis.localStorage = { getItem: () => '' };
const vite = await createServer({ configFile: false, server: { middlewareMode: true, hmr: false } });

/** 실패 시 인증 헤더나 전체 요청을 출력하지 않는다. */
async function ok(request) {
    const response = await request;
    assert.equal(response.success, true, response.errorCode + ' ' + response.message);
    return response.data;
}

try {
    const { publish } = await vite.ssrLoadModule('/src/auth/authStorage.ts');
    const { apiClient } = await vite.ssrLoadModule('/src/api/client.ts');
    apiClient.defaults.adapter = config => axios.getAdapter('http')({
        ...config, baseURL: 'http://127.0.0.1:' + port + '/api', proxy: false, maxRedirects: 0
    });
    const [teams, groups, projects, finance, settlements] = await Promise.all(
        ['workspace', 'groups', 'projects', 'finance', 'settlements'].map(name =>
            vite.ssrLoadModule('/src/api/rest/' + name + '.ts')));
    publish(owner);
    const actor = owner.userId;
    const { workspaceId: id } = await ok(teams.createWorkspace({ name: 'Studio' }));
    const { workspaceId: other } = await ok(teams.createWorkspace({ name: 'Other' }));
    const invitation = await ok(teams.createWorkspaceMemberInvitation(id, 'project-' + worker.userId + '@example.test'));
    publish(worker);
    assert.equal((await teams.getPendingWorkspaceInvitations())[0].invitationId, invitation.invitationId);
    await ok(teams.acceptWorkspaceInvitation(invitation.invitationId));
    assert.equal((await teams.getWorkspaces())[0].myRole, 'MEMBER');
    const { myWorkspaceMemberId: member } = await teams.getSelf(id);
    assert.equal((await finance.getWorkspaceAnalytics(id, worker.userId, { scopeType: 'PROJECT' })).success, false);
    publish(owner);
    const { channelId } = await ok(teams.createWorkspaceChannel(id, actor, { name: 'Main' }));
    const { taskTypeId } = await ok(teams.createWorkspaceTaskType(id, actor, { name: 'Review test' }));
    owner.workspaceRole = 'OWNER';
    worker.workspaceRole = 'MEMBER';
    const created = await ok(projects.createWorkspaceProject(id, { title: 'Pilot', channelId, videoType: 'LONG', status: 'EDITING' }, owner));
    const key = created.projectId;
    assert.equal((await projects.getWorkspaceProject(other, key, owner)).success, false);
    assert.equal((await ok(projects.getWorkspaceProjects(id, { view: 'active', page: 1 }))).items[0].projectId, key);
    assert.equal((await ok(teams.getWorkspaceMemberPage(id, { status: 'ACTIVE' }))).totalCount, 2);
    const choices = await ok(groups.getUngroupedProjects(id));
    const group = await ok(groups.createWorkspaceProjectGroup(id, actor, { name: 'Series', ...groups.selection([key], choices) }));
    assert.equal(group.projects[0].projectId, key);
    assert.equal((await ok(groups.getWorkspaceProjectGroups(id, actor, { status: 'ALL' })))[0].projectGroupId, group.projectGroupId);
    const current = await ok(projects.getWorkspaceProject(id, key, owner));
    assert.equal(current.videoType, 'LONG');
    assert.equal((await projects.updateWorkspaceProjectStatus(id, key, 'REVIEW', owner, created.version)).errorCode,
        'PROJECT_VERSION_CONFLICT');
    const members = await ok(projects.addProjectMembers(id, key, { workspaceMemberIds: [member], permissionLevel: 'EDIT' }));
    const assigneeProjectMemberId = members.activeMembers.find(row => row.userId === worker.userId).projectMemberId;
    const participant = members.activeMembers.find(row => row.userId === worker.userId);
    await ok(projects.updateProjectMemberPermission(id, key, participant.projectMemberId, 'VIEW'));
    publish(worker);
    const limited = await ok(projects.getWorkspaceProject(id, key, worker));
    assert.equal(Object.hasOwn(limited, 'workerAmount'), false);
    assert.equal(limited.members.find(row => row.userId === worker.userId).permission, 'VIEW');
    publish(owner);
    await ok(projects.updateProjectMemberPermission(id, key, participant.projectMemberId, 'EDIT'));
    publish(worker);
    const edited = await ok(projects.updateWorkspaceProject(id, key, {
        title: 'Edited pilot', channelId, videoType: 'LONG', status: 'EDITING', projectGroupId: null
    }, worker, current.version));
    assert.equal(edited.title, 'Edited pilot');
    publish(owner);
    assert.equal((await ok(projects.getWorkspaceProject(id, key, owner))).projectGroupId, group.projectGroupId);
    const today = new Date().toLocaleDateString('sv-SE', { timeZone: 'Asia/Seoul' });
    const fields = { taskTypeId, assigneeProjectMemberId, workerAmount: '7000.00', startDate: today, endDate: today };
    const { task } = await ok(projects.createProjectTask(id, key, fields));
    publish(worker);
    const query = { page: 1, size: 20, anchorTaskId: task.taskId };
    const page = await ok(projects.getProjectTasks(id, key, query));
    assert.equal(page.page, 1);
    assert.equal(page.items[0].taskId, task.taskId);
    let latest = task;
    for (const status of ['PROGRESS', 'REVIEW', 'COMPLETED']) {
        if (status === 'COMPLETED') publish(owner);
        latest = (await ok(projects.changeProjectTaskStatus(id, key, task.taskId, { status, expectedVersion: latest.version }))).task;
    }
    assert.equal((await projects.updateProjectTask(id, key, task.taskId, { ...fields, expectedVersion: task.version })).errorCode, 'TASK_VERSION_CONFLICT');
    assert.equal((await ok(projects.getWorkspaceProject(id, key, owner))).completedTaskCount, 1);
    await ok(teams.getDashboardSchedule(id, { startDate: today, endDate: today }));
    await ok(teams.getDashboardSummary(id));
    await ok(teams.getDashboardOperations(id));
    assert.equal((await ok(finance.listFinancialTargets(id))).length, 3);
    const base = { scopeType: 'PROJECT', projectId: key, occurredOn: today, entryType: 'OTHER' };
    for (const [kind, amount] of [['EXPENSE', '1000.00'], ['REVENUE', '9000.00']]) {
        const entry = await ok(finance.createFinancialEntry(id, actor, kind, { ...base, amount }));
        const changed = await ok(finance.updateFinancialEntry(id, actor, kind, entry.entryId, { ...base, amount, memo: 'Updated' }, entry.version));
        assert.ok(changed.version > entry.version);
        assert.equal((await finance.voidFinancialEntry(id, actor, kind, entry.entryId, entry.version)).errorCode, kind + '_VERSION_CONFLICT');
        assert.equal((await ok(finance.listFinancialEntries(id, actor, kind))).items[0].entryId, entry.entryId);
    }
    const period = { periodStart: today, periodEnd: today };
    assert.equal((await ok(settlements.listSettlementCandidates(id, actor, period)))[0].workerMemberId, member);
    const draft = await ok(settlements.createWorkspaceSettlement(id, actor, { workerMemberId: member, ...period }));
    const confirmed = await ok(settlements.confirmWorkspaceSettlement(id, actor, draft.settlementId, { expectedVersion: draft.version }));
    const paid = await ok(settlements.markWorkspaceSettlementPaid(id, actor, draft.settlementId, { expectedVersion: confirmed.version }));
    const report = await ok(finance.getWorkspaceAnalytics(id, actor, { scopeType: 'PROJECT', projectId: key }));
    assert.equal(Number(report.financial.actualCost), 8000);
    assert.equal(Number(report.financial.actualRevenue), 9000);
    publish(worker);
    assert.equal((await ok(settlements.listMySettlements(id, {}))).items[0].settlementId, paid.settlementId);
    const personal = await ok(settlements.getMySettlement(id, paid.settlementId));
    assert.equal(personal.status, 'PAID');
    assert.equal(personal.totalAmount, paid.totalAmount);

    // 업로드 완료 프로젝트의 참여 종료는 제작팀 요약에 반영되지 않으므로 포커스 복귀 시 별도로 확인한다.
    publish(owner);
    const beforeUpload = await ok(projects.getWorkspaceProject(id, key, owner));
    await ok(projects.updateWorkspaceProjectStatus(id, key, 'UPLOADED', owner, beforeUpload.version));
    publish(worker);
    const beforeRemoval = await teams.getWorkspaces();
    const roster = await ok(projects.getProjectMembers(id, key, worker));
    assert.equal(roster.status, 'UPLOADED');
    publish(owner);
    await ok(projects.removeProjectMember(id, key, participant.projectMemberId, owner));
    publish(worker);
    assert.deepEqual(await teams.getWorkspaces(), beforeRemoval);
    const { watchProjectAccess } = await vite.ssrLoadModule('/src/navigation/accessRefresh.ts');
    const { projectAccessEvent } = await vite.ssrLoadModule('/src/api/rest/request.ts');
    const checked = Promise.withResolvers();
    const events = [];
    const record = event => events.push(event.detail);
    window.addEventListener(projectAccessEvent, record);
    const stop = watchProjectAccess({ workspaceId: id, ...roster }, worker, checked.resolve);
    try {
        window.dispatchEvent(new Event('focus'));
        await checked.promise;
        assert.deepEqual(events, [{ id: key, denied: true }]);
    } finally {
        stop();
        window.removeEventListener(projectAccessEvent, record);
    }

    publish(owner);
    assert.equal((await teams.removeWorkspaceMember(id, member, actor, 'ADMIN')).errorCode, 'WORKSPACE_MEMBER_ROLE_CHANGED');
    await ok(teams.updateWorkspaceMemberRole(id, member, 'ADMIN', actor, 'MEMBER'));
    publish(worker);
    assert.equal((await teams.getWorkspaces())[0].myRole, 'ADMIN');
    await ok(finance.getWorkspaceAnalytics(id, worker.userId, { scopeType: 'PROJECT_GROUP' }));
    // 서버 응답 유실을 주입해 변경 요청이 재전송되거나 메모리 응답으로 바뀌지 않는지 검사한다.
    let attempts = 0;
    apiClient.defaults.adapter = async () => {
        attempts++;
        throw new axios.AxiosError('offline', 'ERR_NETWORK', undefined, {});
    };
    assert.equal((await settlements.markWorkspaceSettlementPaid(id, actor, paid.settlementId, { expectedVersion: paid.version })).errorCode, 'NETWORK_ERROR');
    assert.equal(attempts, 1);
    assert.equal((await projects.getWorkspaceProjects(id, { view: 'active' })).success, false);
} finally {
    await vite.close();
}
