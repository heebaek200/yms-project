import assert from 'node:assert/strict';
import { after, test } from 'node:test';
import { createMemoryRouter } from 'react-router';
import { createServer } from 'vite';

const vite = await createServer({ configFile: false, server: { middlewareMode: true, ws: false }, appType: 'custom' });
after(() => vite.close());

const { createProjectFormGuard } = await vite.ssrLoadModule('/src/navigation/projectFormGuard.ts');
const {
    confirmUnsavedChanges,
    navigateAfterConfirmation,
    registerUnsavedChangesGuard
} = await vite.ssrLoadModule('/src/navigation/unsavedChangesGuard.ts');
const {
    projectListDestination,
    projectListGroupCorrection,
    projectListScrollTop,
    readProjectListState,
    rememberProjectListPosition
} = await vite.ssrLoadModule('/src/navigation/projectListHistory.ts');

test('관리 권한을 잃으면 더 이상 선택할 수 없는 그룹과 페이지를 제거하고 참여 중인 그룹은 유지한다', async () => {
    const { getProjectGroupOptions, getWorkspaceProjects } = await vite.ssrLoadModule('/src/api/projects/projects.ts');
    const { updateWorkspaceMemberRole } = await vite.ssrLoadModule('/src/api/workspaces/members.ts');
    const owner = { userId: 24601, userName: '테스트 사용자', workspaceRole: 'OWNER' };
    const params = new URLSearchParams('projectGroupId=2&page=2');
    assert.equal(projectListGroupCorrection(params, getProjectGroupOptions(1, owner)), null);
    assert.equal((await updateWorkspaceMemberRole(1, 101, 'MEMBER', 24602, 'OWNER')).success, true);
    const member = { ...owner, workspaceRole: 'MEMBER' };
    const groups = getProjectGroupOptions(1, member);
    const corrected = projectListGroupCorrection(params, groups);
    assert.equal(corrected, '');
    assert.equal((await getWorkspaceProjects(1, Object.fromEntries(new URLSearchParams(corrected)), member)).data.totalCount, 3);
    assert.equal(projectListGroupCorrection(new URLSearchParams('projectGroupId=1&page=2'), groups), null);
    assert.equal(projectListGroupCorrection(new URLSearchParams('page=2'), groups), null);
});

test('그룹 필터 정리는 다른 조건과 생성 폼을 유지하고 원래 이력의 검색 조건을 변경하지 않는다', () => {
    const retained = 'view=archived&status=UPLOADED&channelId=1&participation=MINE&keyword=video&create=true';
    const search = `${retained}&projectGroupId=2&page=3`;
    const params = new URLSearchParams(search);
    assert.equal(projectListGroupCorrection(params, []), retained);
    assert.equal(params.toString(), search);
});

test('생성 저장 중 뒤로가기와 제작팀 전환을 막고 저장된 상세에서 원래 필터 목록으로 복귀한다', async t => {
    const list = '/projects?view=active&channelId=1';
    const create = `${list}&create=true`;
    const router = createMemoryRouter([{ path: '*' }], { initialEntries: ['/dashboard', list, create] });
    t.after(() => router.dispose());
    const guard = createProjectFormGuard({ dirty: true, saving: true });
    t.after(registerUnsavedChangesGuard(guard.confirmDeparture));
    let allowNavigation = false;
    router.getBlocker('project', transition => !allowNavigation && guard.shouldBlock(transition));
    await router.navigate(-1);
    const blocked = router.state.blockers.get('project');
    assert.equal(blocked.state, 'blocked');
    assert.equal(guard.confirmDeparture(), false);
    assert.equal(confirmUnsavedChanges(), false);
    blocked.reset();
    assert.equal(router.state.location.search, '?view=active&channelId=1&create=true');

    allowNavigation = true;
    await router.navigate('/projects/33', { replace: true });
    assert.equal(router.state.location.pathname, '/projects/33');
    router.deleteBlocker('project');
    await router.navigate(-1);
    assert.equal(router.state.location.pathname + router.state.location.search, list);
});

test('변경 없는 수정도 저장 중에는 잠그고 실패 후에는 미저장 입력에만 폐기를 확인한다', t => {
    const move = { currentLocation: { pathname: '/projects/12' }, nextLocation: { pathname: '/projects' } };
    const saving = createProjectFormGuard({ dirty: false, saving: true });
    assert.equal(saving.shouldBlock(move), true);
    assert.equal(saving.shouldBlock({ ...move, nextLocation: move.currentLocation }), true);
    navigateAfterConfirmation(() => assert.equal(saving.shouldBlock(move), true));
    assert.equal(saving.confirmDeparture(), false);
    assert.equal(createProjectFormGuard({ dirty: false, saving: false }), null);

    const original = Object.getOwnPropertyDescriptor(globalThis, 'window');
    const confirm = t.mock.fn(() => false);
    Object.defineProperty(globalThis, 'window', { configurable: true, value: { confirm } });
    t.after(() => {
        if (original) Object.defineProperty(globalThis, 'window', original);
        else delete globalThis.window;
    });
    const dirty = createProjectFormGuard({ dirty: true, saving: false });
    assert.equal(dirty.shouldBlock(move), true);
    assert.equal(dirty.confirmDeparture(), false);
    navigateAfterConfirmation(() => assert.equal(dirty.shouldBlock(move), false));
    assert.equal(confirm.mock.callCount(), 1);
});

test('뒤로가기와 상세 탭의 목록 링크는 같은 필터·위치를 복원하고 알림 포커스는 전달하지 않는다', t => {
    const history = {
        state: { key: 'list', idx: 3, usr: { notificationWorkspaceId: 1, focusFromNotification: true } },
        replaceState(state) { this.state = state; }
    };
    const original = Object.getOwnPropertyDescriptor(globalThis, 'window');
    Object.defineProperty(globalThis, 'window', { configurable: true, value: { history, scrollY: 1417 } });
    t.after(() => {
        if (original) Object.defineProperty(globalThis, 'window', original);
        else delete globalThis.window;
    });

    const params = new URLSearchParams({ view: 'active', keyword: '샘플 + 영상', channelId: '1', page: '2' });
    const detail = rememberProjectListPosition(101, 1, params);
    assert.equal(history.state.key, 'list');
    assert.equal(history.state.idx, 3);
    assert.equal(history.state.usr.notificationWorkspaceId, 1);
    assert.equal(projectListScrollTop(history.state.usr, 101, 1, params), 1417);
    const tab = readProjectListState({ ...detail, focusFromNotification: true, notificationWorkspaceId: 1 });
    assert.deepEqual(tab, detail);
    const link = projectListDestination(tab);
    assert.equal(link.to, `/projects?${params}`);
    assert.equal(projectListScrollTop(link.state, 101, 1, params), 1417);

    // 상세 복귀 후 상단에서 생성 모달을 열었다면 이전 카드 위치로 다시 내리지 않습니다.
    window.scrollY = 0;
    rememberProjectListPosition(101, 1, params);
    assert.equal(projectListScrollTop(history.state.usr, 101, 1, params), 0);
    assert.equal(projectListScrollTop(link.state, 101, 1, params), 1417);
});

test('필터가 없는 목록도 위치를 보존하며 제작팀·사용자·조건이 달라지면 복원하지 않는다', () => {
    const state = { listSearch: '', listPosition: { userId: 101, workspaceId: 1, top: 720 } };
    const params = new URLSearchParams();
    assert.deepEqual(projectListDestination(state), { to: '/projects', state });
    assert.equal(projectListScrollTop(state, 101, 1, params), 720);
    assert.equal(projectListScrollTop(state, 101, 2, params), undefined);
    assert.equal(projectListScrollTop(state, 102, 1, params), undefined);
    for (const value of ['page=2', 'view=archived', 'create=true', 'channelId=1']) {
        assert.equal(projectListScrollTop(state, 101, 1, new URLSearchParams(value)), undefined);
    }
    assert.deepEqual(projectListDestination(null), { to: '/projects', state: undefined });
    assert.equal(projectListScrollTop({ listSearch: '' }, 101, 1, params), undefined);
});
