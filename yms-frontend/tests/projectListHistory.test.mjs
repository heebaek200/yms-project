import assert from 'node:assert/strict';
import { after, test } from 'node:test';
import { createServer } from 'vite';

const vite = await createServer({ configFile: false, server: { middlewareMode: true, ws: false }, appType: 'custom' });
after(() => vite.close());

const {
    projectListDestination,
    projectListScrollTop,
    readProjectListState,
    rememberProjectListPosition
} = await vite.ssrLoadModule('/src/navigation/projectListHistory.ts');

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
