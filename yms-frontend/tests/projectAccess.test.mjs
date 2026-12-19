import test, { after } from 'node:test';
import assert from 'node:assert/strict';
import { setImmediate as tick } from 'node:timers/promises';
import { createServer } from 'vite';

globalThis.window = new EventTarget();
globalThis.localStorage = { getItem: () => '' };
const vite = await createServer({ configFile: false, server: { middlewareMode: true, hmr: false } });
after(() => vite.close());
const { apiClient } = await vite.ssrLoadModule('/src/api/client.ts');
const { publish } = await vite.ssrLoadModule('/src/auth/authStorage.ts');
const { ApiClientError } = await vite.ssrLoadModule('/src/api/errors.ts');
const { completeUpload } = await vite.ssrLoadModule('/src/api/rest/projects.ts');
const { projectAccessEvent, membershipEvent } = await vite.ssrLoadModule('/src/api/rest/request.ts');
const { retryProjectAccess, watchAccess, watchProjectAccess } = await vite.ssrLoadModule('/src/navigation/accessRefresh.ts');
const { deleteViewedProject } = await vite.ssrLoadModule('/src/navigation/projectDeletion.ts');
const context = { userId: 1, workspaceRole: 'MEMBER', userName: 'test' };
publish({ ...context, accessToken: 'test', sessionContext: 'test' });
const member = { userId: 1, active: true, permission: 'EDIT', isOwner: false };
const project = { workspaceId: 3, projectId: 5, version: 2, members: [member], videoContents: [] };
const content = { primaryProjectId: 5, videoContentId: 8, connectedProjectCount: 3 };
const ok = (config, data) => ({ config, status: 200, data: { success: true, data } });

test('제작팀 역할이 그대로여도 프로젝트 EDIT가 VIEW로 바뀌면 화면을 다시 구성한다', async t => {
    const events = [];
    const listener = event => events.push(event.detail);
    window.addEventListener(projectAccessEvent, listener);
    t.after(() => window.removeEventListener(projectAccessEvent, listener));
    let permission = 'EDIT';
    apiClient.defaults.adapter = async config => ok(config, {
        projectInfo: project, projectMembers: [{ ...member, permission }]
    });
    const warnings = [];
    t.after(watchProjectAccess(project, context, failed => warnings.push(failed)));
    window.dispatchEvent(new Event('focus'));
    await tick();
    assert.deepEqual(events, []);
    permission = 'VIEW';
    window.dispatchEvent(new Event('focus'));
    await tick();
    assert.deepEqual(warnings, [false, false]);
    assert.deepEqual(events, [{ id: 5, denied: false }]);
});

test('참여자 화면은 일시 장애 후 재시도하고 소유권이 사라지면 열린 관리 화면을 폐기한다', async t => {
    const roster = { workspaceId: 3, projectId: 5, archived: true, activeMembers: [{ ...member, isOwner: true }] };
    const events = [];
    const record = event => events.push(event.detail);
    window.addEventListener(projectAccessEvent, record);
    t.after(() => window.removeEventListener(projectAccessEvent, record));
    const warnings = [];
    let offline = true;
    let isOwner = true;
    apiClient.defaults.adapter = async config => {
        if (offline) throw new Error('offline');
        return ok(config, { projectInfo: { ...project, archivedAt: '2026-12-19' }, projectMembers: [{ ...member, isOwner }] });
    };
    t.after(watchProjectAccess(roster, context, failed => warnings.push(failed)));
    window.dispatchEvent(new Event('focus'));
    await tick();
    offline = false;
    window.dispatchEvent(new Event(retryProjectAccess));
    await tick();
    assert.deepEqual(warnings, [true, false]);
    assert.deepEqual(events, []);
    isOwner = false;
    window.dispatchEvent(new Event('focus'));
    await tick();
    assert.deepEqual(events, [{ id: 5, denied: false }]);
});

test('제작팀 재조회 장애에는 기존 선택을 유지하고 재시도 성공 시에만 목록을 반영한다', async t => {
    const changes = [];
    const warnings = [];
    let offline = true;
    t.after(watchAccess(async () => {
        if (offline) throw new Error('offline');
        return [3];
    }, value => changes.push(value), failed => warnings.push(failed), membershipEvent));
    window.dispatchEvent(new Event('focus'));
    await tick();
    assert.deepEqual(changes, []);
    assert.deepEqual(warnings, [true]);
    offline = false;
    window.dispatchEvent(new Event(membershipEvent));
    await tick();
    assert.deepEqual(changes, [[3]]);
    assert.deepEqual(warnings, [true, false]);
});

test('삭제 시 보관 프로젝트를 제외하고 활성 연결만 이전하며 전부 보관이면 이전하지 않는다', async () => {
    const requests = [];
    window.confirm = () => true;
    let archived = false;
    apiClient.defaults.adapter = async config => {
        requests.push(config);
        return ok(config, config.method === 'get' ? { connectedProjects: [
            { projectId: 5, archived: false }, { projectId: 6, archived: true }, { projectId: 7, archived }
        ] } : { projectId: 5 });
    };
    for (archived of [false, true]) {
        assert.equal((await deleteViewedProject({ ...project, videoContents: [content] }, true, () => true)).success, true);
        assert.equal(requests.at(-2).url, '/video-contents/8/project-candidates');
        assert.equal(requests.at(-2).params.sourceProjectId, 5);
        assert.deepEqual(JSON.parse(requests.at(-1).data).primaryProjectReassignments,
            archived ? [] : [{ videoContentId: 8, newPrimaryProjectId: 7 }]);
    }
});

test('제작팀 일반 참여자는 관리할 수 있는 동일 그룹 프로젝트만 이전 후보로 사용한다', async () => {
    const requests = [];
    window.confirm = () => true;
    apiClient.defaults.adapter = async config => {
        requests.push(config);
        return ok(config, { connectedProjects: [
            { projectId: 6, projectGroupId: 1, archived: false, canManage: false },
            { projectId: 7, projectGroupId: 2, archived: false, canManage: true }
        ] });
    };
    const result = await deleteViewedProject({ ...project, projectGroupId: 1, videoContents: [content] }, false, () => true);
    assert.equal(result.errorCode, 'INSUFFICIENT_PROJECT_PERMISSIONS');
    assert.deepEqual(requests.map(row => row.method), ['get']);
});

test('화면 이탈 뒤 도착한 후보와 삭제 응답은 후속 확인이나 목록 이동에 사용하지 않는다', async () => {
    for (const videoContents of [[content], []]) {
        const pending = Promise.withResolvers();
        let current = true;
        let confirmations = 0;
        window.confirm = () => { confirmations++; return true; };
        apiClient.defaults.adapter = async config => {
            await pending.promise;
            return ok(config, { projectId: 5, connectedProjects: [] });
        };
        const result = deleteViewedProject({ ...project, videoContents }, true, () => current);
        await tick();
        current = false;
        pending.resolve();
        assert.equal(await result, undefined);
        assert.equal(confirmations, videoContents.length ? 0 : 1);
    }
});

test('업로드 완료 충돌 시 한 번만 저장하고 최신 프로젝트 조회를 요청한다', async () => {
    const methods = [];
    let reloads = 0;
    apiClient.defaults.adapter = async config => {
        methods.push(config.method);
        throw new ApiClientError({ kind: 'SERVER', status: 409, errorCode: 'PROJECT_VERSION_CONFLICT', message: 'conflict' });
    };
    const result = await completeUpload(project, context, () => reloads++);
    assert.equal(result.errorCode, 'PROJECT_VERSION_CONFLICT');
    assert.deepEqual(methods, ['patch']);
    assert.equal(reloads, 1);
});
