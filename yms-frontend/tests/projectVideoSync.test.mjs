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
    return receiver => {
        const events = pending.splice(0);
        const unsubscribe = receiver.workspaces.subscribeMockWorkspaceMembershipChanges(owner.userId, () => {});
        try {
            for (const event of [...events, ...events]) target.dispatchEvent(Object.assign(new Event('storage'), event));
        } finally {
            unsubscribe();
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
    await verifyFailure(() => source.projects.deleteWorkspaceProject(1, 11, owner, reassign(101, 15)));
});
