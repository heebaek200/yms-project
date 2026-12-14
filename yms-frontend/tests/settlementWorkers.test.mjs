import assert from 'node:assert/strict';
import { after, test } from 'node:test';
import { createElement } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { createServer } from 'vite';

const vite = await createServer({
    configFile: false,
    cacheDir: 'node_modules/.vite-settlement-workers-test',
    environments: {
        ssr: {
            optimizeDeps: { include: ['react/jsx-runtime', 'react/jsx-dev-runtime'], noDiscovery: true }
        }
    },
    server: { middlewareMode: true, ws: false },
    appType: 'custom'
});
after(() => vite.close());

const { getWorkspaceMemberPage } = await vite.ssrLoadModule('/src/api/workspaces/members.ts');
const { readSettlementQuery } = await vite.ssrLoadModule('/src/routes/settlementQuery.ts');
const { default: SettlementFilters } = await vite.ssrLoadModule('/src/components/settlements/SettlementFilters.tsx');
const { SettlementWorker } = await vite.ssrLoadModule('/src/components/settlements/SettlementDetails.tsx');
const owner = 24601;
const admin = 24603;

async function workers(request, userId = owner) {
    const result = await getWorkspaceMemberPage(1, { status: 'ALL', ...request }, userId);
    assert.equal(result.success, true, result.message);
    return result.data;
}

test('작업자를 ID 순으로 조회하고 마지막 페이지의 탈퇴·제외 상태를 구분한다', async () => {
    const first = await workers({ size: 4 }, admin);
    assert.deepEqual(first.items.map(member => member.workspaceMemberId), [101, 102, 103, 104]);
    assert.equal(first.totalCount, 6);
    const last = await workers({ size: 4, page: 9 });
    assert.equal(last.page, 2);
    assert.deepEqual(last.items.map(member => renderToStaticMarkup(createElement(SettlementWorker, member))),
        ['박휴식 · 탈퇴', '최제외 · 제외됨']);
});

test('검색 결과와 무관하게 URL에서 이전 작업자를 조회하고 다른 제작팀 멤버는 노출하지 않는다', async () => {
    const params = new URLSearchParams('workerMemberId=106&page=3&settlementId=41');
    const query = readSettlementQuery(params);
    const [search, selected, outside] = await Promise.all([
        workers({ keyword: ' 이편집 ', page: 2 }),
        workers({ workspaceMemberId: query.workerMemberId }),
        workers({ workspaceMemberId: 201 })
    ]);
    assert.deepEqual(search.items.map(member => member.name), ['이편집']);
    assert.equal(search.page, 1);
    assert.deepEqual(selected.items.map(member => member.name), ['최제외']);
    assert.deepEqual(outside, { items: [], totalCount: 0, page: 1, size: 20 });
});

test('관리자 권한 및 검색 조건을 검증하고 기본 조회에서는 활동 중인 멤버만 반환한다', async () => {
    const [member, former, badId, badPage, badSize, badStatus, active] = await Promise.all([
        getWorkspaceMemberPage(1, {}, 24604),
        getWorkspaceMemberPage(1, {}, 24605),
        getWorkspaceMemberPage(1, { workspaceMemberId: 0 }, owner),
        getWorkspaceMemberPage(1, { page: 0 }, owner),
        getWorkspaceMemberPage(1, { size: 101 }, owner),
        getWorkspaceMemberPage(1, { status: 'INVALID' }, owner),
        getWorkspaceMemberPage(1, {}, owner)
    ]);
    assert.equal(member.errorCode, 'FORBIDDEN_WORKSPACE_ADMIN');
    assert.equal(former.errorCode, 'FORBIDDEN_WORKSPACE_ACCESS');
    for (const response of [badId, badPage, badSize]) assert.equal(response.errorCode, 'INVALID_INPUT_VALUE');
    assert.equal(badStatus.errorCode, 'INVALID_FILTER_OPTION');
    assert.equal(active.data.totalCount, 4);
    assert.ok(active.data.items.every(item => item.status === 'ACTIVE'));
});

test('저장 중인 정산의 날짜·작업자 검색·상태·전체 초기화를 함께 잠근다', () => {
    const markup = renderToStaticMarkup(createElement(SettlementFilters, {
        workspaceId: 1, userId: owner, saving: true, query: { status: 'DRAFT' }, onChange() {}
    }));
    assert.match(markup, /role="group" aria-label="정산 필터"/);
    assert.match(markup, /role="combobox"/);
    assert.match(markup, /aria-label="정산 필터 초기화"/);
    assert.equal(markup.match(/<(?:input|select|button)\b[^>]* disabled=""/g)?.length, 5);
});
