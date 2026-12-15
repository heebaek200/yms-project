import assert from 'node:assert/strict';
import { after, test } from 'node:test';
import { createServer } from 'vite';

const vite = await createServer({ configFile: false, server: { middlewareMode: true, ws: false }, appType: 'custom' });
after(() => vite.close());

const finance = await vite.ssrLoadModule('/src/api/finance/financialEntries.ts');
const { financeTargetId, readFinanceQuery } = await vite.ssrLoadModule('/src/pages/financeQuery.ts');
const { getWorkspaceProjectGroup, getWorkspaceProjectGroups, getUngroupedProjects, createWorkspaceProjectGroup } = await vite.ssrLoadModule('/src/api/projectGroups/projectGroups.ts');
const { readProject, removeProject } = await vite.ssrLoadModule('/src/api/projects/projectStore.ts');
const { getWorkspaceChannels, createWorkspaceChannel, deleteWorkspaceChannel } = await vite.ssrLoadModule('/src/api/workspaces/channels.ts');
const { sumMoney, subtractMoney } = await vite.ssrLoadModule('/src/utils/decimal.ts');

const workspaceId = 1;
const owner = 24601;
const admin = 24603;
const member = 24604;
const request = { entryType: 'STUDIO', amount: '1,234.56원', occurredOn: '2026-11-30' };

function data(response) {
    assert.equal(response.success, true, response.message);
    return response.data;
}

const list = (query, userId = owner) => finance.listFinancialEntries(workspaceId, userId, 'EXPENSE', query);
const create = (target, userId = owner, fields = request) => finance.createFinancialEntry(workspaceId, userId, 'EXPENSE', { ...fields, ...target });
const group = async () => data(await getWorkspaceProjectGroup(workspaceId, owner, 1));

test('checks current membership before exposing group totals, project candidates or channel rates', async () => {
    for (const [teamId, actor, errorCode] of [
        [1, member, 'FORBIDDEN_WORKSPACE_ADMIN'],
        [2, owner, 'FORBIDDEN_WORKSPACE_ADMIN'],
        [2, member, 'FORBIDDEN_WORKSPACE_ACCESS'],
        [7, owner, 'FORBIDDEN_WORKSPACE_ACCESS']
    ]) {
        const responses = await Promise.all([
            getWorkspaceProjectGroup(teamId, actor, 1),
            getWorkspaceProjectGroups(teamId, actor),
            getUngroupedProjects(teamId, actor),
            createWorkspaceProjectGroup(teamId, actor, { name: '권한 검증' }),
            createWorkspaceChannel(teamId, actor, { name: '권한 검증' }),
            deleteWorkspaceChannel(teamId, actor, 1)
        ]);
        for (const response of responses) {
            assert.equal(response.errorCode, errorCode);
            assert.equal(Object.hasOwn(response, 'data'), false);
        }
    }

    assert.equal((await getWorkspaceChannels(2, member)).errorCode, 'FORBIDDEN_WORKSPACE_ACCESS');
    const channels = data(await getWorkspaceChannels(2, owner));
    assert.ok(channels.length > 0);
    for (const channel of channels) {
        assert.equal(Object.hasOwn(channel, 'longFormRate'), false);
        assert.equal(Object.hasOwn(channel, 'shortFormRate'), false);
    }
    assert.ok(data(await getWorkspaceChannels(1, admin))[0].longFormRate);
    assert.equal(data(await getWorkspaceProjectGroup(1, admin, 1)).projectGroupId, 1);
});

test('preserves seed totals and shows only directly attributed entries in group and channel filters', async () => {
    const groupDetail = await group();
    assert.equal(readProject(workspaceId, 11).directExpenseAmount, '300000.00');
    assert.equal(readProject(workspaceId, 11).directRevenueAmount, '450000.00');
    const rows = data(await list({ scopeType: 'PROJECT_GROUP', projectGroupId: 1 }, admin)).items;
    assert.deepEqual(rows.map(row => row.entryId), groupDetail.directExpenses.map(row => row.entryId));
    assert.equal(rows[0].amount, '500000.00');
    assert.equal(data(await list({ scopeType: 'CHANNEL', channelId: 1 })).items.some(row => row.projectId === 11), false);
});

test('normalizes URL attribution for both the editor and finance list', async () => {
    const fromUrl = search => readFinanceQuery(new URLSearchParams(search), 'expenseType');
    const query = fromUrl('scopeType=PROJECT_GROUP&projectGroupId=1&projectId=11&channelId=2&expenseType=EQUIPMENT');
    assert.equal(query.scopeType, 'PROJECT_GROUP');
    assert.equal(financeTargetId(query), 1);
    assert.equal(query.projectId, undefined);
    assert.equal(query.channelId, undefined);
    assert.deepEqual(data(await list(query)).items.map(entry => entry.entryId), [101]);

    const groupOnly = fromUrl('scopeType=PROJECT_GROUP&projectId=11');
    assert.equal(groupOnly.scopeType, 'PROJECT_GROUP');
    assert.equal(financeTargetId(groupOnly), null);
    assert.equal(groupOnly.projectId, undefined);

    const workspace = fromUrl('scopeType=WORKSPACE&channelId=2&projectId=11');
    assert.equal(workspace.scopeType, 'WORKSPACE');
    assert.equal(financeTargetId(workspace), null);
    assert.equal(workspace.channelId, undefined);
    const project = fromUrl('projectId=11');
    assert.equal(project.scopeType, 'PROJECT');
    assert.equal(financeTargetId(project), 11);
    assert.equal(fromUrl('projectId=11&channelId=2').scopeType, undefined);
});

test('validates permissions, exclusive attribution, dates and exact decimal amounts', async () => {
    const crossWorkspace = { scopeType: 'CHANNEL', channelId: 21 };
    const groupTarget = { scopeType: 'PROJECT_GROUP', projectGroupId: 1 };
    const workspace = { scopeType: 'WORKSPACE' };
    const responses = await Promise.all([
        list({}, member),
        finance.listFinancialTargets(workspaceId, member),
        create(groupTarget, member),
        finance.updateFinancialEntry(workspaceId, member, 'EXPENSE', 101, { ...request, ...groupTarget }),
        finance.voidFinancialEntry(workspaceId, member, 'EXPENSE', 101),
        create(crossWorkspace),
        create({ ...groupTarget, channelId: 1 }),
        create(workspace, owner, { ...request, amount: '-1' }),
        create(workspace, owner, { ...request, amount: '10,000,000,000,000.00' }),
        create(workspace, owner, { ...request, occurredOn: '2026-02-29' })
    ]);
    assert.deepEqual(responses.slice(0, 5).map(response => response.errorCode), Array(5).fill('FORBIDDEN'));
    assert.deepEqual(responses.slice(5).map(response => response.errorCode), Array(5).fill('INVALID_INPUT_VALUE'));
    const revenue = data(await finance.createFinancialEntry(workspaceId, admin, 'REVENUE', {
        scopeType: 'WORKSPACE', entryType: 'YOUTUBE_PLATFORM', occurredOn: request.occurredOn, amount: '1.1'
    }));
    assert.equal(revenue.amount, '1.10');
    assert.equal(revenue.projectId, null);
    assert.equal(data(await finance.listFinancialEntries(2, 24621, 'REVENUE', { status: 'ALL' })).items.some(row => row.entryId === revenue.entryId), false);
});

test('keeps one record across group detail, new attribution and void history', async () => {
    const originalCost = (await group()).actualCost;
    const groupTarget = { scopeType: 'PROJECT_GROUP', projectGroupId: 1 };
    const groupEntry = data(await create(groupTarget));
    assert.equal(groupEntry.amount, '1234.56');
    assert.equal((await group()).actualCost, sumMoney([originalCost, groupEntry.amount]));
    const channelRequest = { ...request, scopeType: 'CHANNEL', channelId: 4 };
    assert.equal((await finance.updateFinancialEntry(workspaceId, owner, 'EXPENSE', groupEntry.entryId, channelRequest, 1)).success, false);
    const moved = data(await finance.updateFinancialEntry(workspaceId, owner, 'EXPENSE', groupEntry.entryId, channelRequest));
    assert.equal(moved.projectGroupId, null);
    assert.equal((await group()).actualCost, originalCost);
    assert.equal((await deleteWorkspaceChannel(workspaceId, owner, 4)).errorCode, 'CHANNEL_IN_USE');
    assert.deepEqual(data(await list({ channelId: 4, entryType: 'STUDIO' })).items.map(entry => entry.entryId), [moved.entryId]);
    data(await finance.voidFinancialEntry(workspaceId, owner, 'EXPENSE', moved.entryId));
    assert.equal(data(await list({ channelId: 4 })).totalCount, 0);
    assert.equal(data(await list({ channelId: 4, status: 'VOIDED' })).items[0].status, 'VOIDED');
    assert.equal((await finance.updateFinancialEntry(workspaceId, owner, 'EXPENSE', moved.entryId, channelRequest)).errorCode, 'INVALID_RESOURCE_STATE');
    assert.equal((await deleteWorkspaceChannel(workspaceId, owner, 4)).errorCode, 'CHANNEL_IN_USE');
});

test('preserves deleted project attribution until void, and rejects new or edited entries', async () => {
    const projectTarget = { scopeType: 'PROJECT', projectId: 12 };
    const targets = data(await finance.listFinancialTargets(workspaceId, owner));
    assert.match(targets.find(target => target.scopeType === 'PROJECT' && target.id === 12).name, /보관/);
    assert.match(targets.find(target => target.scopeType === 'CHANNEL' && target.id === 4).name, /비활성/);
    assert.match(targets.find(target => target.scopeType === 'PROJECT_GROUP' && target.id === 3).name, /완료/);

    const entry = data(await create(projectTarget));
    assert.equal(readProject(workspaceId, 12).directExpenseAmount, '101234.56');
    const costBeforeDelete = (await group()).actualCost;
    removeProject(12);
    assert.equal((await group()).actualCost, costBeforeDelete);
    assert.equal((await create(projectTarget)).errorCode, 'INVALID_INPUT_VALUE');
    assert.equal((await finance.updateFinancialEntry(workspaceId, owner, 'EXPENSE', entry.entryId, { ...request, scopeType: 'WORKSPACE' })).errorCode, 'INVALID_RESOURCE_STATE');
    const deletedRows = data(await list({ ...projectTarget, status: 'ALL', size: 1 }));
    assert.equal(deletedRows.totalCount, 2);
    assert.equal(deletedRows.items[0].targetDeleted, true);
    assert.match(deletedRows.items[0].targetName, /^삭제된 프로젝트 · /);
    assert.equal(data(await list({ ...projectTarget, status: 'ALL', size: 1, page: 2 })).items[0].entryId, 205);
    data(await finance.voidFinancialEntry(workspaceId, owner, 'EXPENSE', entry.entryId));
    assert.equal((await group()).actualCost, subtractMoney(costBeforeDelete, entry.amount));
});
