import assert from 'node:assert/strict';
import { test } from 'node:test';
import { createServer } from 'vite';

const owner = { userId: 24601, userName: '테스트 사용자', workspaceRole: 'OWNER' };
const member = { userId: 24604, userName: '이편집', workspaceRole: 'MEMBER' };

function data(response) {
    assert.equal(response.success, true, response.message);
    return response.data;
}

/** 각 탭에서 프로젝트 번호와 영상 번호가 독립적으로 발급되도록 저장소를 분리합니다. */
async function openTab(t) {
    const server = await createServer({
        configFile: false, optimizeDeps: { noDiscovery: true },
        server: { middlewareMode: true, ws: false, watch: null }, appType: 'custom'
    });
    t.after(() => server.close());
    return {
        projects: await server.ssrLoadModule('/src/api/projects/projects.ts'),
        groups: await server.ssrLoadModule('/src/api/projectGroups/projectGroups.ts'),
        members: await server.ssrLoadModule('/src/api/projects/projectMembers.ts'),
        tasks: await server.ssrLoadModule('/src/api/projects/projectTasks.ts'),
        store: await server.ssrLoadModule('/src/api/projects/projectStore.ts'),
        youtube: await server.ssrLoadModule('/src/api/projects/youtube.ts'),
        workspaces: await server.ssrLoadModule('/src/api/workspaces/members.ts'),
        analytics: await server.ssrLoadModule('/src/api/analytics/analytics.ts')
    };
}

/** 구독 이후에 실제 발행된 알림을 상대 탭에 두 번 전달해 중복 처리와 재전송을 검사합니다. */
function captureChanges(t) {
    const previous = Object.getOwnPropertyDescriptor(globalThis, 'window');
    const target = new EventTarget();
    const pending = [];
    target.localStorage = {
        setItem: (key, newValue) => pending.push({ key, newValue }),
        removeItem: key => pending.push({ key, newValue: null })
    };
    Object.defineProperty(globalThis, 'window', { configurable: true, value: target });
    t.after(() => {
        if (previous) Object.defineProperty(globalThis, 'window', previous);
        else Reflect.deleteProperty(globalThis, 'window');
    });
    return (receiver, accept = () => true) => {
        const events = pending.splice(0).filter(event => !event.newValue || accept(JSON.parse(event.newValue)));
        const close = [receiver].flat().map(tab => tab.workspaces.subscribeMockWorkspaceMembershipChanges(owner.userId, () => {}));
        try {
            for (const event of [...events, ...events]) target.dispatchEvent(Object.assign(new Event('storage'), event));
        } finally {
            for (const unsubscribe of close) unsubscribe();
        }
        assert.deepEqual(pending, []);
    };
}

function reassign(videoContentId, newPrimaryProjectId) {
    return { primaryProjectReassignments: [{ videoContentId, newPrimaryProjectId }], confirmContentPerformanceMove: true };
}

function snapshot(tab) {
    return { projects: tab.store.readProjects(), deleted: tab.store.readDeletedProjectFinance(1) };
}

test('탭마다 발급한 영상 번호가 같아도 공유하지 않은 영상과 게시물을 다른 프로젝트에 노출하지 않는다', async t => {
    const source = await openTab(t);
    const target = await openTab(t);
    assert.equal((await target.projects.getWorkspaceProject(1, 15, member)).errorCode, 'PROJECT_NOT_FOUND');
    for (const [tab, title, youtubeVideo] of [[source, '공유본', 'sharedClip1'], [target, '내부본', 'hiddenClip1']]) {
        const created = data(await tab.youtube.createProjectVideoContent(1, 15, {
            title, videoType: 'LONG', initialPublication: { channelId: 1, youtubeVideo }
        }, owner));
        assert.equal(created.videoContents[0].videoContentId, 102);
    }
    const deliver = captureChanges(t);
    data(await source.youtube.connectVideoContentProject(1, 15, 102, 14, 0, owner));
    deliver(target);
    data(await source.projects.deleteWorkspaceProject(1, 15, owner, reassign(102, 14)));
    deliver(target);

    const shared = data(await source.projects.getWorkspaceProject(1, 14, member));
    assert.equal(shared.videoContents[0].title, '공유본');
    const received = data(await target.projects.getWorkspaceProject(1, 14, member));
    assert.ok(received.videoContents.every(video => video.title !== '내부본'
        && video.publications.every(publication => publication.youtubeVideoId !== 'hiddenClip1')));
    assert.equal(target.store.readProject(1, 15), null);
    const deleted = target.store.readDeletedProjectFinance(1).find(project => project.projectId === 15);
    const original = deleted.videoContents.find(video => video.title === '내부본');
    assert.equal(original.primaryProjectId, 15);
    assert.deepEqual(original.connectedProjectIds, [15]);
    assert.equal(original.primaryProjectHistory.length, 1);
    assert.equal(original.publications[0].youtubeVideoId, 'hiddenClip1');
});

test('같은 번호의 다른 영상도 대표가 필요하면 삭제를 막고 연결 해제 후에는 양쪽에서 삭제한다', async t => {
    const source = await openTab(t);
    const target = await openTab(t);
    const deliver = captureChanges(t);
    window.navigator = globalThis.navigator;
    for (const [tab, title] of [[source, '공유본'], [target, '내부본']]) {
        data(await tab.youtube.createProjectVideoContent(1, 15, { title, videoType: 'LONG' }, owner));
    }
    data(await source.youtube.connectVideoContentProject(1, 15, 102, 14, 0, owner));
    deliver(target);
    data(await target.youtube.connectVideoContentProject(1, 15, 102, 11, 0, owner));
    deliver(source);
    const remove = () => source.projects.deleteWorkspaceProject(1, 15, owner, reassign(102, 14));
    const before = [source, target].map(snapshot);
    const denied = await remove();
    assert.equal(denied.errorCode, 'PRIMARY_PROJECT_REASSIGNMENT_REQUIRED');
    assert.ok(!denied.message.includes('내부본'));
    assert.deepEqual([source, target].map(snapshot), before);
    data(await target.youtube.disconnectVideoContentProject(1, 15, 102, 11, 1, owner));
    deliver(source);
    data(await remove());
    deliver(target);
    for (const tab of [source, target]) assert.equal(tab.store.readProject(1, 15), null);
    assert.equal(target.store.readProject(1, 14).videoContents.length, 0);
    assert.equal(source.store.readProject(1, 14).videoContents[0].primaryProjectId, 14);
});

test('새 프로젝트 생성과 영상 연결을 놓친 탭도 삭제 알림만으로 대표와 성과를 한 번 복구한다', async t => {
    const source = await openTab(t);
    const { projectId } = data(await source.projects.createWorkspaceProject(1, {
        title: '새 집계 프로젝트', channelId: 1, status: 'EDITING', videoType: 'LONG'
    }, owner));
    data(await source.youtube.connectVideoContentProject(1, 11, 101, projectId, 0, owner));
    const target = await openTab(t);
    assert.equal(target.store.readProject(1, projectId), null);
    const deliver = captureChanges(t);
    data(await source.projects.deleteWorkspaceProject(1, 11, owner, reassign(101, projectId)));
    deliver(target);

    const histories = await Promise.all([source, target].map(async tab => {
        assert.equal(tab.store.readProject(1, 11), null);
        const project = data(await tab.projects.getWorkspaceProject(1, projectId, owner));
        assert.equal(project.ownerWorkspaceMemberId, 101);
        assert.equal(project.videoContents.length, 1);
        const [video] = project.videoContents;
        assert.equal(video.primaryProjectId, projectId);
        assert.equal(video.version, 2);
        assert.equal(video.primaryProjectHistory.length, 2);
        assert.equal(tab.store.readProject(1, 12).videoContents[0].primaryProjectId, projectId);
        const metrics = data(await tab.analytics.getWorkspaceAnalytics(1, owner.userId, { scopeType: 'PROJECT', projectId }));
        assert.equal(metrics.contentMetrics.cumulative.viewCount, 170000);
        assert.equal(metrics.publicationSync.length, 3);
        return video.primaryProjectHistory;
    }));
    assert.deepEqual(histories[1], histories[0]);
});

test('다른 탭에서만 추가한 활성 연결도 새 대표를 지정하기 전에는 원래 프로젝트 삭제를 막는다', async t => {
    const source = await openTab(t);
    const target = await openTab(t);
    const deliver = captureChanges(t);
    // 초기 연결 12를 먼저 삭제해 새로 연결한 15만 대표 후보가 되게 합니다.
    data(await source.projects.deleteWorkspaceProject(1, 12, owner));
    deliver(target);
    data(await target.youtube.connectVideoContentProject(1, 11, 101, 15, 0, owner));
    deliver(source);
    const before = [source, target].map(snapshot);
    const deletion = await source.projects.deleteWorkspaceProject(1, 11, owner);
    assert.equal(deletion.errorCode, 'PRIMARY_PROJECT_REASSIGNMENT_REQUIRED');
    deliver(target);
    assert.deepEqual([source, target].map(snapshot), before);
    data(await source.projects.deleteWorkspaceProject(1, 11, owner, reassign(101, 15)));
    deliver(target);
    for (const tab of [source, target]) {
        const [video] = tab.store.readProject(1, 15).videoContents;
        assert.equal(video.primaryProjectId, 15);
        assert.equal(video.version, 2);
    }
});

test('영상 연결과 반대쪽 탭의 연결 해제를 중복 수신해도 공유 사본과 버전이 한 번만 바뀐다', async t => {
    const source = await openTab(t);
    const target = await openTab(t);
    const deliver = captureChanges(t);
    data(await source.youtube.connectVideoContentProject(1, 11, 101, 15, 0, owner));
    deliver(target);
    const check = (tab, linked) => {
        const { videoContents } = tab.store.readProject(1, 15);
        assert.equal(videoContents.length, linked ? 1 : 0);
        const [video] = tab.store.readProject(1, 11).videoContents;
        assert.equal(video.version, linked ? 1 : 2);
        assert.equal(video.primaryProjectId, 11);
        assert.deepEqual(video.connectedProjectIds, linked ? [11, 12, 15] : [11, 12]);
        assert.deepEqual(tab.store.readProject(1, 12).videoContents, [video]);
        if (linked) assert.deepEqual(videoContents, [video]);
    };
    for (const tab of [source, target]) check(tab, true);
    data(await target.youtube.disconnectVideoContentProject(1, 11, 101, 15, 1, owner));
    deliver(source);
    for (const tab of [source, target]) check(tab, false);
});

test('공유 영상 제목 수정 뒤 오래된 해제를 거부하고 최신 버전으로 해제하면 타 탭에서도 접근이 사라진다', async t => {
    const source = await openTab(t);
    const target = await openTab(t);
    const deliver = captureChanges(t);
    data(await source.youtube.connectVideoContentProject(1, 11, 101, 15, 0, owner));
    deliver(target);
    data(await target.youtube.updateVideoContent(1, 11, 101, { title: '변경한 제목', videoType: 'LONG', expectedVersion: 1 }, owner));
    deliver(source);
    const unlink = version => source.youtube.disconnectVideoContentProject(1, 11, 101, 15, version, owner);
    assert.equal((await unlink(1)).errorCode, 'VIDEO_CONTENT_VERSION_CONFLICT');
    data(await unlink(2));
    deliver(target);
    for (const tab of [source, target]) {
        const video = tab.store.readProject(1, 11).videoContents[0];
        assert.equal(video.title, '변경한 제목');
        assert.equal(video.version, 3);
        assert.deepEqual(tab.store.readProject(1, 15).videoContents, []);
    }
});

test('대표를 바꾸고 해당 프로젝트를 삭제하면 양쪽에서 대표 이력이 일치하고 작업 생성을 거부한다', async t => {
    const source = await openTab(t);
    const target = await openTab(t);
    const deliver = captureChanges(t);
    data(await source.youtube.connectVideoContentProject(1, 11, 101, 15, 0, owner));
    deliver(target);
    data(await source.youtube.changeVideoContentPrimaryProject(1, 11, 101, {
        newPrimaryProjectId: 15, expectedVersion: 1, changeReasonType: 'MERGED', confirmContentPerformanceMove: true
    }, owner));
    deliver(target);
    assert.equal(target.store.readProject(1, 15).videoContents[0].primaryProjectId, 15);
    data(await source.projects.deleteWorkspaceProject(1, 15, owner, reassign(101, 11)));
    deliver(target);
    for (const tab of [source, target]) {
        assert.equal(tab.store.readProject(1, 15), null);
        const video = tab.store.readProject(1, 11).videoContents[0];
        assert.deepEqual(video.primaryProjectHistory.map(item => item.toProjectId), [11, 15, 11]);
        assert.equal(video.version, 3);
        assert.equal((await tab.tasks.createProjectTask(1, 15, {
            taskTypeId: 1, assigneeProjectMemberId: 1500101, workerAmount: '1000.00'
        }, owner)).errorCode, 'PROJECT_NOT_FOUND');
    }
    assert.deepEqual(target.store.readProject(1, 11).videoContents, source.store.readProject(1, 11).videoContents);
});

test('서로의 변경을 받기 전에 같은 버전으로 확정한 제목 수정과 해제를 모두 보존한다', async t => {
    const source = await openTab(t);
    const target = await openTab(t);
    const deliver = captureChanges(t);
    data(await source.youtube.connectVideoContentProject(1, 11, 101, 15, 0, owner));
    deliver(target);
    const results = await Promise.all([
        target.youtube.updateVideoContent(1, 11, 101, { title: '동시 편집', videoType: 'LONG', expectedVersion: 1 }, owner),
        source.youtube.disconnectVideoContentProject(1, 11, 101, 15, 1, owner)
    ]);
    results.forEach(data);
    deliver([source, target]);
    for (const tab of [source, target]) {
        const video = tab.store.readProject(1, 11).videoContents[0];
        assert.equal(video.title, '동시 편집');
        assert.equal(video.version, 3);
        assert.deepEqual(video.connectedProjectIds, [11, 12]);
        assert.deepEqual(tab.store.readProject(1, 15).videoContents, []);
    }
});

test('대표 변경을 놓친 탭은 삭제 수신 시 이전 변경을 복구한 뒤 삭제를 한 번만 적용한다', async t => {
    const source = await openTab(t);
    const target = await openTab(t);
    const deliver = captureChanges(t);
    data(await source.youtube.connectVideoContentProject(1, 11, 101, 15, 0, owner));
    deliver(target);
    window.BroadcastChannel = globalThis.BroadcastChannel;
    const close = [source.workspaces.subscribeMockWorkspaceMembershipChanges(owner.userId, () => {})];
    try {
        close.push(target.workspaces.subscribeMockWorkspaceMembershipChanges(owner.userId, () => {}));
        data(await source.youtube.changeVideoContentPrimaryProject(1, 11, 101, {
            newPrimaryProjectId: 15, expectedVersion: 1, changeReasonType: 'MERGED', confirmContentPerformanceMove: true
        }, owner));
        data(await source.projects.deleteWorkspaceProject(1, 15, owner, reassign(101, 11)));
        deliver([], change => change.kind === 'DELETED');
        assert.equal((await target.projects.getWorkspaceProject(1, 15, owner)).errorCode, 'PROJECT_NOT_FOUND');
        assert.deepEqual(target.store.readProject(1, 11).videoContents, source.store.readProject(1, 11).videoContents);
        assert.equal(target.store.readDeletedProjectFinance(1).filter(item => item.projectId === 15).length, 1);
    } finally {
        for (const unsubscribe of close) unsubscribe();
    }
});

test('접근할 수 없는 대표와 그룹을 숨기고 실제 연결 수와 본인이 읽을 수 있는 ID만 반환한다', async t => {
    const tab = await openTab(t);
    const viewer = { userId: 24603, userName: '김관리', workspaceRole: 'ADMIN' };
    data(await tab.workspaces.updateWorkspaceMemberRole(1, 103, 'MEMBER', owner.userId));
    data(await tab.members.addProjectMembers(1, 15, { workspaceMemberIds: [103], permissionLevel: 'VIEW' }, owner));
    data(await tab.youtube.connectVideoContentProject(1, 11, 101, 15, 0, owner));
    const read = async who => data(await tab.projects.getWorkspaceProject(1, 15, who)).videoContents[0];
    const video = await read(viewer);
    assert.equal(video.primaryProjectId, null);
    assert.deepEqual(video.connectedProjectIds, [15]);
    assert.equal(video.connectedProjectCount, 3);
    assert.deepEqual(video.primaryProjectHistory, []);
    assert.equal(video.publications.length, 3);
    const original = await read(owner);
    assert.equal(original.primaryProjectId, 11);
    assert.deepEqual(original.connectedProjectIds, [11, 12, 15]);
    assert.equal(original.primaryProjectHistory[0].toProjectGroupName, '신제품 카메라 협찬');
    const project = tab.store.readProject(1, 11);
    tab.store.replaceProject({ ...project, projectGroupId: null, projectGroupName: null });
    data(await tab.members.addProjectMembers(1, 11, { workspaceMemberIds: [103], permissionLevel: 'VIEW' }, owner));
    const visible = await read(viewer);
    assert.deepEqual(visible.connectedProjectIds, [11, 15]);
    assert.equal(visible.primaryProjectHistory[0].toProjectId, 11);
    assert.equal(visible.primaryProjectHistory[0].toProjectGroupId, null);
    assert.equal(visible.primaryProjectHistory[0].toProjectGroupName, null);
});

test('중복 연결은 현재 버전일 때만 성공하고 오래된 버전이면 충돌한다', async t => {
    const tab = await openTab(t);
    const connect = version => tab.youtube.connectVideoContentProject(1, 11, 101, 15, version, owner);
    data(await connect(0));
    assert.equal((await connect(0)).errorCode, 'VIDEO_CONTENT_VERSION_CONFLICT');
    assert.equal(data(await connect(1)).videoContents[0].version, 1);
});

test('보관 연결만 남으면 새 대표를 받지 않고 삭제된 대표와 성과 이력을 양쪽 탭에 유지한다', async t => {
    const source = await openTab(t);
    const target = await openTab(t);
    const deliver = captureChanges(t);
    const before = snapshot(source);
    const invalid = await source.projects.deleteWorkspaceProject(1, 11, owner, reassign(101, 12));
    assert.equal(invalid.errorCode, 'PRIMARY_PROJECT_REASSIGNMENT_REQUIRED');
    assert.deepEqual(snapshot(source), before);
    const original = source.store.readProject(1, 12).videoContents[0];
    data(await source.projects.deleteWorkspaceProject(1, 11, owner));
    deliver(target);
    for (const tab of [source, target]) {
        assert.equal(tab.store.readProject(1, 11), null);
        assert.deepEqual(tab.store.readProject(1, 12).videoContents[0], original);
    }
});

for (const path of ['그룹 연결 해제', '프로젝트 수정']) {
    test(`${path} 후 양쪽 탭이 그룹 간 대표 변경 권한과 성과 이동을 같은 기준으로 검증한다`, async t => {
        const source = await openTab(t);
        const target = await openTab(t);
        const deliver = captureChanges(t);
        data(await source.projects.setWorkspaceProjectArchived(1, 12, false, owner));
        deliver(target);
        const candidates = tab => tab.youtube.readPrimaryProjectCandidates(1, 11, 101, member).map(item => item.projectId);
        assert.deepEqual(candidates(target), [12]);
        if (path === '그룹 연결 해제') data(await source.groups.removeProjectFromProjectGroup(1, owner.userId, 1, 12));
        else data(await source.projects.updateWorkspaceProject(1, 12, {
            ...source.store.readProject(1, 12), projectGroupId: null
        }, owner));
        deliver(target);
        const request = { newPrimaryProjectId: 12, expectedVersion: 0, changeReasonType: 'MERGED' };
        for (const tab of [source, target]) {
            assert.deepEqual(candidates(tab), []);
            const change = actor => tab.youtube.changeVideoContentPrimaryProject(1, 11, 101, request, actor);
            assert.equal((await change(member)).errorCode, 'PRIMARY_PROJECT_GROUP_PERMISSION_REQUIRED');
            assert.equal((await change(owner)).errorCode, 'CONTENT_PERFORMANCE_MOVE_CONFIRMATION_REQUIRED');
        }
        data(await target.youtube.changeVideoContentPrimaryProject(1, 11, 101, {
            ...request, confirmContentPerformanceMove: true
        }, owner));
        deliver(source);
        const video = tab => tab.store.readProject(1, 11).videoContents[0];
        assert.deepEqual(video(source).primaryProjectHistory, video(target).primaryProjectHistory);
        assert.equal(video(source).primaryProjectHistory.at(-1).toProjectGroupId, null);
    });
}

test('그룹 생성·일괄 연결은 양쪽 탭의 같은 프로젝트에 반영하고 동기화 실패 시 전부 보존한다', async t => {
    const source = await openTab(t);
    const target = await openTab(t);
    const deliver = captureChanges(t);
    const create = () => source.groups.createWorkspaceProjectGroup(1, owner.userId, { name: '테스트 그룹', projectIds: [15] });
    const failed = t.mock.method(window.localStorage, 'setItem', () => { throw new Error('Storage full'); });
    assert.equal((await create()).errorCode, 'INTERNAL_SERVER_ERROR');
    failed.mock.restore();
    assert.equal(source.store.readProject(1, 15).projectGroupId, null);
    const group = data(await create());
    deliver(target);
    assert.equal(target.store.readProject(1, 15).projectGroupId, group.projectGroupId);
    data(await target.groups.addProjectsToProjectGroup(1, owner.userId, group.projectGroupId, { projectIds: [14] }));
    deliver(source);
    assert.equal(source.store.readProject(1, 14).projectGroupName, '테스트 그룹');
    const denied = t.mock.method(window.localStorage, 'setItem', () => { throw new Error('Storage full'); });
    assert.equal((await source.groups.removeProjectFromProjectGroup(1, owner.userId, group.projectGroupId, 14)).errorCode,
        'INTERNAL_SERVER_ERROR');
    denied.mock.restore();
    assert.equal(source.store.readProject(1, 14).projectGroupId, group.projectGroupId);
    data(await source.groups.updateWorkspaceProjectGroup(1, owner.userId, group.projectGroupId, {
        name: '변경된 그룹', status: 'ACTIVE'
    }));
    deliver(target);
    for (const id of [14, 15]) assert.equal(target.store.readProject(1, id).projectGroupName, '변경된 그룹');
});

test('제목만 저장하는 동안 수신한 그룹 해제는 양쪽 탭의 연결과 비용 집계에 유지된다', async t => {
    const source = await openTab(t);
    const target = await openTab(t);
    const deliver = captureChanges(t);
    data(await source.projects.setWorkspaceProjectArchived(1, 12, false, owner));
    deliver(target);
    const project = target.store.readProject(1, 12);
    data(await source.groups.removeProjectFromProjectGroup(1, owner.userId, 1, 12));
    const saving = target.projects.updateWorkspaceProject(1, 12, { ...project, title: '제목만 변경' }, owner);
    deliver(target);
    const saved = data(await saving);
    assert.equal(saved.title, '제목만 변경');
    assert.equal(saved.projectGroupId, null);
    for (const tab of [source, target]) {
        const group = data(await tab.groups.getWorkspaceProjectGroup(1, owner.userId, 1));
        assert.deepEqual(group.projects.map(item => item.projectId), [11]);
        assert.equal(group.actualCost, '2000000.00');
    }
});

test('직접 지정한 그룹과 다른 변경이 겹치면 첫 이동을 유지하고 명시적 재시도만 허용한다', async t => {
    const source = await openTab(t);
    const target = await openTab(t);
    const deliver = captureChanges(t);
    const request = { ...target.store.readProject(1, 12), projectGroupId: 2 };
    data(await source.groups.removeProjectFromProjectGroup(1, owner.userId, 1, 12));
    const saving = target.projects.updateWorkspaceProject(1, 12, request, owner);
    deliver(target);
    assert.equal((await saving).errorCode, 'PROJECT_GROUP_CHANGED');
    assert.equal(target.store.readProject(1, 12).projectGroupId, null);
    data(await target.projects.updateWorkspaceProject(1, 12, request, owner));
    deliver(source);
    assert.equal(source.store.readProject(1, 12).projectGroupId, 2);
});

for (const side of ['출발', '도착']) {
    test(`성과 이동을 확인한 뒤 저장 중 ${side} 그룹이 바뀌면 재확인 전까지 대표·이력을 보존한다`, async t => {
        const source = await openTab(t);
        const target = await openTab(t);
        const deliver = captureChanges(t);
        data(await source.projects.setWorkspaceProjectArchived(1, 12, false, owner));
        data(await source.groups.removeProjectFromProjectGroup(1, owner.userId, 1, 12));
        deliver(target);
        const change = confirmContentPerformanceMove => target.youtube.changeVideoContentPrimaryProject(1, 11, 101, {
            newPrimaryProjectId: 12, expectedVersion: 0, changeReasonType: 'MERGED', changeReason: '사유 유지', confirmContentPerformanceMove
        }, owner);
        assert.equal((await change(false)).errorCode, 'CONTENT_PERFORMANCE_MOVE_CONFIRMATION_REQUIRED');
        if (side === '도착') data(await source.groups.addProjectsToProjectGroup(1, owner.userId, 2, { projectIds: [12] }));
        else data(await source.projects.updateWorkspaceProject(1, 11, {
            ...source.store.readProject(1, 11), projectGroupId: 2, confirmContentPerformanceMove: true
        }, owner));
        const saving = change(true);
        deliver(target);
        assert.equal((await saving).errorCode, 'PROJECT_GROUP_CHANGED');
        const original = target.store.readProject(1, 11).videoContents[0];
        assert.deepEqual([original.primaryProjectId, original.version, original.primaryProjectHistory.length], [11, 0, 1]);
        assert.equal((await change(false)).errorCode, 'CONTENT_PERFORMANCE_MOVE_CONFIRMATION_REQUIRED');
        data(await change(true));
        deliver(source);
        for (const tab of [source, target]) {
            const video = tab.store.readProject(1, 11).videoContents[0];
            const entry = video.primaryProjectHistory.at(-1);
            assert.deepEqual([video.primaryProjectId, video.version, video.primaryProjectHistory.length], [12, 1, 2]);
            assert.deepEqual([entry.fromProjectGroupId, entry.toProjectGroupId], side === '도착' ? [1, 2] : [2, null]);
            assert.equal(entry.reason, '사유 유지');
        }
    });
}

test('그룹 상세 구독은 해제·일괄 연결마다 해당 그룹과 목록만 한 번 다시 조회한다', async t => {
    const source = await openTab(t);
    const target = await openTab(t);
    const deliver = captureChanges(t);
    const reads = [];
    const subscribe = (team, group) => target.groups.subscribeGroupProjectChanges(team, group, () => reads.push([team, group]));
    const close = [subscribe(1, 1), subscribe(1, 2), subscribe(1, null), subscribe(2, null)];
    data(await source.groups.removeProjectFromProjectGroup(1, owner.userId, 1, 12));
    deliver(target);
    await Promise.resolve();
    assert.deepEqual(reads.splice(0), [[1, 1], [1, null]]);
    data(await source.groups.addProjectsToProjectGroup(1, owner.userId, 2, { projectIds: [14, 15] }));
    deliver(target);
    await Promise.resolve();
    assert.deepEqual(reads.splice(0), [[1, 2], [1, null]]);
    data(await source.groups.removeProjectFromProjectGroup(1, owner.userId, 2, 15));
    deliver(target);
    for (const unsubscribe of close) unsubscribe();
    await Promise.resolve();
    assert.deepEqual(reads, []);
});

test('그룹과 제작 단계를 동시에 변경하면 저장 실패 시 둘 다 유지하고 재시도 시 한 번만 반영한다', async t => {
    const source = await openTab(t);
    const target = await openTab(t);
    const deliver = captureChanges(t);
    const current = source.store.readProject(1, 12);
    const save = () => source.projects.updateWorkspaceProject(1, 12, { ...current, status: 'REVIEW', projectGroupId: null }, owner);
    const failed = t.mock.method(window.localStorage, 'setItem', () => { throw new Error('Storage full'); });
    assert.equal((await save()).errorCode, 'INTERNAL_SERVER_ERROR');
    failed.mock.restore();
    assert.deepEqual(source.store.readProject(1, 12), current);
    data(await save());
    deliver(target);
    for (const tab of [source, target]) {
        const project = tab.store.readProject(1, 12);
        assert.equal(project.projectGroupId, null);
        assert.equal(project.archivedAt, null);
        assert.equal(project.status, 'REVIEW');
        assert.equal(project.statusHistory.length, current.statusHistory.length + 1);
    }
});

test('대표 후보 보관·복원은 다른 후보를 유지하고 현재 대표 보관 시 변경을 차단한다', async t => {
    const tab = await openTab(t);
    data(await tab.youtube.connectVideoContentProject(1, 11, 101, 15, 0, owner));
    const candidates = () => tab.youtube.readPrimaryProjectCandidates(1, 15, 101, owner)?.map(item => item.projectId);
    assert.deepEqual(candidates(), [15]);
    data(await tab.projects.setWorkspaceProjectArchived(1, 12, false, owner));
    assert.deepEqual(candidates(), [12, 15]);
    data(await tab.projects.setWorkspaceProjectArchived(1, 12, true, owner));
    assert.deepEqual(candidates(), [15]);
    data(await tab.projects.updateWorkspaceProjectStatus(1, 11, 'UPLOADED', owner));
    data(await tab.projects.setWorkspaceProjectArchived(1, 11, true, owner));
    assert.equal(tab.youtube.readPrimaryProjectCandidates(1, 15, 101, owner), null);
});

test('대표 삭제 후 활성 프로젝트를 연결하면 관리자가 역사적 대표를 바꾸고 성과는 한 번만 이전한다', async t => {
    const source = await openTab(t);
    const target = await openTab(t);
    const deliver = captureChanges(t);
    data(await source.projects.deleteWorkspaceProject(1, 11, owner));
    data(await source.projects.setWorkspaceProjectArchived(1, 12, false, owner));
    data(await source.youtube.connectVideoContentProject(1, 12, 101, 15, 0, owner));
    deliver(target);
    const before = snapshot(source);
    const request = { newPrimaryProjectId: 15, expectedVersion: 1, changeReasonType: 'MERGED', changeReason: '집계 재개' };
    const change = options => source.youtube.changeVideoContentPrimaryProject(1, 12, 101, { ...request, ...options }, owner);
    assert.equal((await change({ expectedVersion: 0 })).errorCode, 'VIDEO_CONTENT_VERSION_CONFLICT');
    assert.equal((await change({})).errorCode, 'CONTENT_PERFORMANCE_MOVE_CONFIRMATION_REQUIRED');
    assert.deepEqual(snapshot(source), before);
    data(await change({ confirmContentPerformanceMove: true }));
    deliver(target);
    for (const tab of [source, target]) {
        assert.equal(tab.store.readProject(1, 11), null);
        const video = data(await tab.projects.getWorkspaceProject(1, 12, owner)).videoContents[0];
        assert.equal(video.primaryProjectId, 15);
        assert.equal(video.version, 2);
        assert.deepEqual(video.primaryProjectHistory.map(item => item.toProjectId), [11, 15]);
        const last = video.primaryProjectHistory.at(-1);
        assert.equal(last.fromProjectId, 11);
        assert.equal(last.fromProjectGroupName, '신제품 카메라 협찬');
        assert.equal(last.reason, '집계 재개');
        const metrics = data(await tab.analytics.getWorkspaceAnalytics(1, owner.userId, { scopeType: 'PROJECT', projectId: 15 }));
        assert.equal(metrics.contentMetrics.cumulative.viewCount, 170000);
        assert.equal(metrics.publicationSync.length, 3);
    }
});

test('복원된 단일 활성 연결도 역사적 대표를 대신할 수 있고 일반 편집자는 삭제된 대표에 접근할 수 없다', async t => {
    const tab = await openTab(t);
    data(await tab.projects.deleteWorkspaceProject(1, 11, owner));
    data(await tab.projects.setWorkspaceProjectArchived(1, 12, false, owner));
    const request = { newPrimaryProjectId: 12, expectedVersion: 0, changeReasonType: 'CONNECTION_CORRECTION' };
    const video = data(await tab.projects.getWorkspaceProject(1, 12, member)).videoContents[0];
    assert.equal(video.primaryProjectId, null);
    assert.deepEqual(video.primaryProjectHistory, []);
    assert.equal(tab.youtube.readPrimaryProjectCandidates(1, 12, 101, member), null);
    assert.deepEqual(tab.youtube.readPrimaryProjectCandidates(1, 12, 101, owner).map(item => item.projectId), [12]);
    assert.equal((await tab.youtube.changeVideoContentPrimaryProject(1, 12, 101, request, member)).success, false);
    const result = data(await tab.youtube.changeVideoContentPrimaryProject(1, 12, 101, request, owner));
    assert.equal(result.videoContents[0].primaryProjectId, 12);
});

test('기존 대표가 보관 중이면 다른 활성 연결에서 시도한 대표 변경도 거부하고 복원 후 허용한다', async t => {
    const tab = await openTab(t);
    data(await tab.youtube.connectVideoContentProject(1, 11, 101, 15, 0, owner));
    data(await tab.projects.updateWorkspaceProjectStatus(1, 11, 'UPLOADED', owner));
    data(await tab.projects.setWorkspaceProjectArchived(1, 11, true, owner));
    const before = snapshot(tab);
    const change = () => tab.youtube.changeVideoContentPrimaryProject(1, 15, 101, {
        newPrimaryProjectId: 15, expectedVersion: 1, changeReasonType: 'MERGED', confirmContentPerformanceMove: true
    }, owner);
    assert.equal((await change()).errorCode, 'ARCHIVED_PROJECT_VIDEO_CONTENT_CHANGE_FORBIDDEN');
    assert.deepEqual(snapshot(tab), before);
    data(await tab.projects.setWorkspaceProjectArchived(1, 11, false, owner));
    assert.equal(data(await change()).videoContents[0].primaryProjectId, 15);
});

test('대표 삭제 직후 새 대표를 다시 보관하면 뒤늦게 받은 삭제 알림이 새 보관 상태를 덮지 않는다', async t => {
    const source = await openTab(t);
    const target = await openTab(t);
    const deliver = captureChanges(t);
    data(await source.projects.setWorkspaceProjectArchived(1, 12, false, owner));
    data(await source.projects.deleteWorkspaceProject(1, 11, owner, reassign(101, 12)));
    data(await source.projects.setWorkspaceProjectArchived(1, 12, true, owner));
    const delayed = [];
    deliver(target, change => {
        if (change.kind !== 'DELETED') return true;
        delayed.push(change);
        return false;
    });
    for (const change of delayed) window.localStorage.setItem('yms-mock-workspace-membership-change', JSON.stringify(change));
    deliver(target);
    assert.equal(target.store.readProject(1, 11), null);
    const project = target.store.readProject(1, 12);
    assert.ok(project.archivedAt);
    assert.equal(project.archivedAt, source.store.readProject(1, 12).archivedAt);
    assert.equal(project.videoContents[0].primaryProjectId, 12);
    assert.equal(project.videoContents[0].version, 1);
});

test('다른 탭에서만 연결한 마지막 후보의 보관과 복원에 따라 대표 지정 의무가 바뀐다', async t => {
    const source = await openTab(t);
    const target = await openTab(t);
    const deliver = captureChanges(t);
    window.navigator = globalThis.navigator;
    data(await target.youtube.createProjectVideoContent(1, 15, { title: '내부본', videoType: 'LONG' }, owner));
    data(await target.youtube.connectVideoContentProject(1, 15, 102, 11, 0, owner));
    deliver(source);
    data(await source.projects.updateWorkspaceProjectStatus(1, 11, 'UPLOADED', owner));
    deliver(target);
    for (const archived of [true, false, true]) {
        data(await source.projects.setWorkspaceProjectArchived(1, 11, archived, owner));
        deliver(target);
        assert.equal(Boolean(target.store.readProject(1, 11).archivedAt), archived);
        // 잠금의 보유 Promise가 완료되고 Web Locks에 해제 결과가 반영된 뒤 조회합니다.
        await new Promise(resolve => setImmediate(resolve));
        assert.equal(await source.store.hasOtherTabPrimary(1, 15), !archived);
    }
    data(await source.projects.deleteWorkspaceProject(1, 15, owner));
    deliver(target);
    assert.equal(target.store.readProject(1, 15), null);
    const video = target.store.readProject(1, 11).videoContents.find(item => item.videoContentId === 102);
    assert.equal(video.primaryProjectId, 15);
});

test('중복·대상 외·잘못된 ID의 대표 재지정 요청은 삭제와 이력 변경 전에 거부한다', async t => {
    const tab = await openTab(t);
    data(await tab.youtube.connectVideoContentProject(1, 11, 101, 15, 0, owner));
    const before = snapshot(tab);
    const first = { videoContentId: 101, newPrimaryProjectId: 15 };
    for (const [id, items] of [
        [11, [first, first]], [11, [{ ...first, newPrimaryProjectId: 12 }, first]],
        [15, [{ ...first, newPrimaryProjectId: 11 }]], [11, [first, { ...first, videoContentId: 999 }]],
        [11, [{ ...first, newPrimaryProjectId: 0 }]], [11, [null]]
    ]) {
        const result = await tab.projects.deleteWorkspaceProject(1, id, owner, {
            primaryProjectReassignments: items, confirmContentPerformanceMove: true
        });
        assert.equal(result.errorCode, 'INVALID_INPUT_VALUE');
        assert.deepEqual(snapshot(tab), before);
    }
});

test('현재 대표 재지정은 버전을 먼저 검증하고 성공해도 새 버전·이력·동기화 신호를 만들지 않는다', async t => {
    const tab = await openTab(t);
    data(await tab.youtube.connectVideoContentProject(1, 11, 101, 15, 0, owner));
    const before = snapshot(tab);
    captureChanges(t);
    window.localStorage.setItem = () => { throw Error('변경 신호 발행 금지'); };
    const repeat = expectedVersion => tab.youtube.changeVideoContentPrimaryProject(1, 11, 101, {
        newPrimaryProjectId: 11, expectedVersion, changeReasonType: 'MERGED'
    }, owner);
    assert.equal((await repeat(0)).errorCode, 'VIDEO_CONTENT_VERSION_CONFLICT');
    assert.equal(data(await repeat(1)).videoContents[0].version, 1);
    assert.deepEqual(snapshot(tab), before);
});

test('동기화 저장 실패 시 영상 연결과 대표 이전, 삭제 이력이 두 탭 모두에서 그대로 유지된다', async t => {
    const source = await openTab(t);
    const target = await openTab(t);
    const deliver = captureChanges(t);
    const connect = () => source.youtube.connectVideoContentProject(1, 11, 101, 15, 0, owner);
    const verifyFailure = async operation => {
        const before = [source, target].map(snapshot);
        const write = t.mock.method(window.localStorage, 'setItem', () => { throw new Error('Storage full'); });
        const response = await operation();
        write.mock.restore();
        assert.equal(response.errorCode, 'INTERNAL_SERVER_ERROR');
        deliver(target);
        assert.deepEqual([source, target].map(snapshot), before);
    };
    await verifyFailure(connect);
    data(await connect());
    deliver(target);
    await verifyFailure(() => source.youtube.disconnectVideoContentProject(1, 11, 101, 15, 1, owner));
    await verifyFailure(() => source.youtube.updateVideoContent(1, 11, 101, {
        videoType: 'LONG', title: '저장 실패', expectedVersion: 1
    }, owner));
    await verifyFailure(() => source.youtube.changeVideoContentPrimaryProject(1, 11, 101, {
        newPrimaryProjectId: 15, expectedVersion: 1, changeReasonType: 'MERGED', confirmContentPerformanceMove: true
    }, owner));
    await verifyFailure(() => source.projects.deleteWorkspaceProject(1, 11, owner, reassign(101, 15)));
});
