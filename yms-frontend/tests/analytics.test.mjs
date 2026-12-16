import assert from 'node:assert/strict';
import { after, test } from 'node:test';
import { createServer } from 'vite';

const vite = await createServer({ configFile: false, server: { middlewareMode: true, ws: false }, appType: 'custom' });
after(() => vite.close());

const analytics = await vite.ssrLoadModule('/src/api/analytics/analytics.ts');
const finance = await vite.ssrLoadModule('/src/api/finance/financialEntries.ts');
const tasks = await vite.ssrLoadModule('/src/api/projects/projectTaskStore.ts');
const projects = await vite.ssrLoadModule('/src/api/projects/projectStore.ts');
const projectApi = await vite.ssrLoadModule('/src/api/projects/projects.ts');
const youtube = await vite.ssrLoadModule('/src/api/projects/youtube.ts');
const settlements = await vite.ssrLoadModule('/src/api/settlements/settlements.ts');
const channels = await vite.ssrLoadModule('/src/api/workspaces/channels.ts');
const queryRoutes = await vite.ssrLoadModule('/src/routes/analyticsQuery.ts');

const workspaceId = 1;
const owner = 24601;
const admin = 24603;
const member = 24604;
const ownerContext = { userId: owner, userName: '테스트 사용자', workspaceRole: 'OWNER' };

function data(response) {
    assert.equal(response.success, true, response.message);
    return response.data;
}

const read = (query, userId = owner) => analytics.getWorkspaceAnalytics(workspaceId, userId, query);
const targets = (userId = owner) => analytics.listAnalyticsTargets(workspaceId, userId);

function projectRow(result, projectId) {
    const row = result.projects.find(item => item.projectId === projectId);
    assert.ok(row, `Project #${projectId} 응답 행이 필요합니다.`);
    return row;
}

function groupRow(result, projectGroupId) {
    const row = result.projectGroups.find(item => item.projectGroupId === projectGroupId);
    assert.ok(row, `ProjectGroup #${projectGroupId} 응답 행이 필요합니다.`);
    return row;
}

function addTask(props) {
    const stored = tasks.readStoredProjectTask(workspaceId, 11, 101);
    assert.ok(stored);
    const { taskId: _taskId, ...seed } = stored;
    return tasks.insertStoredProjectTask({
        ...seed,
        content: '분석 집계 회귀 테스트',
        workerAmount: '1.00',
        status: 'COMPLETED',
        completedAt: '2032-01-01T00:00:00Z',
        createdAt: '2031-12-31T00:00:00Z',
        deletedAt: null,
        deletedByName: null,
        ...props
    });
}

test('normalizes analytics URLs while preserving only portable workspace filters', () => {
    const params = new URLSearchParams('scopeType=PROJECT_GROUP&startDate=2026-09-01&endDate=2026-10-31&channelId=2&projectGroupId=1&projectId=12&projectStatus=UPLOADED');
    const query = queryRoutes.readAnalyticsQuery(params);
    assert.deepEqual(query, {
        scopeType: 'PROJECT_GROUP', startDate: '2026-09-01', endDate: '2026-10-31',
        channelId: 2, projectGroupId: 1, projectId: 12, projectStatus: 'UPLOADED'
    });
    assert.equal(queryRoutes.hasInvalidAnalyticsFilters(params, query), false);
    assert.equal(queryRoutes.analyticsPath(query), '/analytics?scopeType=PROJECT_GROUP&startDate=2026-09-01&endDate=2026-10-31&channelId=2&projectGroupId=1&projectId=12&projectStatus=UPLOADED');

    const invalidParams = new URLSearchParams('scopeType=INVALID&channelId=0&projectStatus=UNKNOWN&startDate=2026-99-99');
    const normalized = queryRoutes.readAnalyticsQuery(invalidParams);
    assert.deepEqual(normalized, {
        scopeType: 'PROJECT', startDate: '2026-99-99', endDate: undefined,
        channelId: undefined, projectGroupId: undefined, projectId: undefined, projectStatus: undefined
    });
    assert.equal(queryRoutes.hasInvalidAnalyticsFilters(invalidParams, normalized), true);

    const portable = queryRoutes.readAnalyticsWorkspaceSwitchQuery(new URLSearchParams(
        'projectId=12&scopeType=PROJECT_GROUP&startDate=2026-09-01&channelId=2&projectStatus=UPLOADED&unknown=x&projectGroupId=1&endDate=2026-10-31'
    ));
    assert.equal(portable.toString(), 'scopeType=PROJECT_GROUP&startDate=2026-09-01&projectStatus=UPLOADED&endDate=2026-10-31');
    assert.equal(queryRoutes.readAnalyticsWorkspaceSwitchQuery(new URLSearchParams('startDate=2026-01-01')).toString(), 'startDate=2026-01-01');
});

test('enforces finance access and returns only targets from the selected workspace', async () => {
    const targetData = data(await targets(admin));
    assert.ok(targetData.channels.some(item => item.channelId === 4));
    assert.ok(targetData.projectGroups.some(item => item.projectGroupId === 3));
    assert.ok(targetData.projects.some(item => item.projectId === 12 && item.archived && !item.deleted));
    assert.ok(targetData.projects.every(item => item.projectId < 31));

    assert.equal((await read({ scopeType: 'PROJECT' }, member)).errorCode, 'FORBIDDEN_FINANCE_ACCESS');
    assert.equal((await targets(member)).errorCode, 'FORBIDDEN_FINANCE_ACCESS');
    assert.equal((await analytics.getWorkspaceAnalytics(1, 24621, { scopeType: 'PROJECT' })).errorCode, 'FORBIDDEN_WORKSPACE_ACCESS');
    assert.equal((await analytics.getWorkspaceAnalytics(7, owner, { scopeType: 'PROJECT' })).errorCode, 'FORBIDDEN_WORKSPACE_ACCESS');
});

test('reports seed Project finance once and keeps content performance outside the financial period', async () => {
    const result = data(await read({ scopeType: 'PROJECT', projectId: 11, startDate: '2026-01-01', endDate: '2026-12-31' }));
    assert.deepEqual(result.financial, {
        actualCost: '850000.00', actualRevenue: '450000.00', profit: '-400000.00',
        roi: '-47.058824', revenueCostRatio: '0.529412'
    });
    assert.deepEqual(result.revenueByType, [{ revenueType: 'AFFILIATE', amount: '450000.00' }]);
    assert.equal(result.projectGroups.length, 0);
    assert.equal(projectRow(result, 11).financial.actualCost, '850000.00');
    assert.deepEqual(result.contentMetrics.current, {
        viewCount: 50000, likeCount: 3200, commentCount: 180,
        estimatedPlatformRevenue: '150000.000000', completeness: 'COMPLETE',
        includedPublicationCount: 1, missingPublicationCount: 0
    });
    assert.equal(result.contentMetrics.cumulative.viewCount, 170000);
    assert.equal(result.contentMetrics.cumulative.estimatedPlatformRevenue, '480000.000000');
    assert.equal(result.publicationSync.length, 3);

    const periodWithoutFinance = data(await read({ scopeType: 'PROJECT', projectId: 11, startDate: '2000-01-01', endDate: '2000-01-01' }));
    assert.equal(periodWithoutFinance.financial.actualCost, '0.00');
    assert.deepEqual(periodWithoutFinance.contentMetrics, result.contentMetrics);

    const empty = data(await read({ scopeType: 'PROJECT', projectId: 13 }));
    assert.deepEqual(empty.financial, { actualCost: '0.00', actualRevenue: '0.00', profit: '0.00', roi: null, revenueCostRatio: null });
    assert.deepEqual(empty.contentMetrics.current, {
        viewCount: null, likeCount: null, commentCount: null, estimatedPlatformRevenue: null,
        completeness: 'UNAVAILABLE', includedPublicationCount: 0, missingPublicationCount: 0
    });
});

test('uses completedAt in Seoul time and excludes unfinished or deleted Tasks', async () => {
    addTask({ workerAmount: '11.11', completedAt: '2032-01-01T14:59:59Z' });
    addTask({ workerAmount: '22.22', completedAt: '2032-01-01T15:00:00Z' });
    addTask({ workerAmount: '33.33', status: 'REVIEW', completedAt: null });
    addTask({ workerAmount: '44.44', completedAt: '2032-01-01T12:00:00Z', deletedAt: '2032-01-02T00:00:00Z', deletedByName: '테스트 사용자' });

    const first = data(await read({ scopeType: 'PROJECT', projectId: 11, startDate: '2032-01-01', endDate: '2032-01-01' }));
    const second = data(await read({ scopeType: 'PROJECT', projectId: 11, startDate: '2032-01-02', endDate: '2032-01-02' }));
    assert.equal(first.financial.actualCost, '11.11');
    assert.equal(second.financial.actualCost, '22.22');
    assert.equal((await read({ scopeType: 'PROJECT', startDate: '2032-02-30' })).errorCode, 'INVALID_DATE_RANGE');
    assert.equal((await read({ scopeType: 'PROJECT', startDate: '2032-02-02', endDate: '2032-02-01' })).errorCode, 'INVALID_DATE_RANGE');
    assert.equal((await read({ scopeType: 'INVALID' })).errorCode, 'INVALID_FILTER_OPTION');
    assert.equal((await read({ scopeType: 'PROJECT', projectStatus: 'UNKNOWN' })).errorCode, 'INVALID_FILTER_OPTION');
    assert.equal((await read({ scopeType: 'PROJECT', channelId: 21 })).errorCode, 'CHANNEL_NOT_FOUND');
    assert.equal((await read({ scopeType: 'PROJECT', projectGroupId: 999 })).errorCode, 'PROJECT_GROUP_NOT_FOUND');
    assert.equal((await read({ scopeType: 'PROJECT', projectId: 31 })).errorCode, 'PROJECT_NOT_FOUND');
});

test('applies group direct finance exactly once and separates it only for Channel filters', async () => {
    const dates = { startDate: '2026-09-01', endDate: '2026-09-30' };
    const whole = data(await read({ scopeType: 'PROJECT_GROUP', projectGroupId: 1, ...dates }));
    assert.equal(whole.financial.actualCost, '1000000.00');
    assert.equal(whole.financial.actualRevenue, '10000000.00');
    assert.equal(groupRow(whole, 1).directFinancial.includedInTotals, true);
    assert.equal(whole.projects.filter(item => item.projectGroupId === 1 && !item.deleted).length, 2);

    for (const filter of [{ projectId: 11 }, { projectStatus: 'REVIEW' }, { projectId: 11, projectStatus: 'REVIEW' }]) {
        const filtered = data(await read({ scopeType: 'PROJECT_GROUP', projectGroupId: 1, ...dates, ...filter }));
        assert.equal(filtered.financial.actualCost, '800000.00');
        assert.equal(filtered.financial.actualRevenue, '10000000.00');
        assert.equal(groupRow(filtered, 1).directFinancial.includedInTotals, true);
        assert.deepEqual(filtered.projects.map(item => item.projectId), [11]);
    }

    const byChannel = data(await read({ scopeType: 'PROJECT_GROUP', projectGroupId: 1, channelId: 1, ...dates }));
    assert.equal(byChannel.financial.actualCost, '300000.00');
    assert.equal(byChannel.financial.actualRevenue, '0.00');
    assert.deepEqual(byChannel.revenueByType, []);
    assert.deepEqual(groupRow(byChannel, 1).directFinancial, { actualCost: '500000.00', actualRevenue: '10000000.00', includedInTotals: false });

    const directOnly = data(await read({ scopeType: 'PROJECT_GROUP', projectGroupId: 1, projectStatus: 'CANCELLED', ...dates }));
    assert.equal(directOnly.projects.length, 0);
    assert.equal(directOnly.projectGroups.length, 1);
    assert.equal(directOnly.financial.actualCost, '500000.00');
    assert.equal(directOnly.financial.actualRevenue, '10000000.00');
    assert.deepEqual(directOnly.revenueByType, [{ revenueType: 'SPONSORSHIP', amount: '10000000.00' }]);

    const explicitEmptyChannel = data(await read({ scopeType: 'PROJECT_GROUP', projectGroupId: 1, channelId: 3, ...dates }));
    assert.equal(explicitEmptyChannel.projectGroups.length, 1);
    assert.equal(explicitEmptyChannel.financial.actualCost, '0.00');
    assert.equal(groupRow(explicitEmptyChannel, 1).directFinancial.includedInTotals, false);

    const noMatchingGroup = data(await read({ scopeType: 'PROJECT_GROUP', projectStatus: 'CANCELLED', ...dates }));
    assert.equal(noMatchingGroup.projectGroups.length, 0);
    assert.equal(noMatchingGroup.financial.actualCost, '0.00');
});

test('restores group sponsorship once without losing project revenue when the Channel filter is cleared', async () => {
    const query = {
        scopeType: 'PROJECT_GROUP', projectGroupId: 1, projectId: 11, projectStatus: 'REVIEW',
        startDate: '2026-09-01', endDate: '2026-10-31'
    };
    const affiliate = { revenueType: 'AFFILIATE', amount: '450000.00' };
    const sponsorship = { revenueType: 'SPONSORSHIP', amount: '10000000.00' };

    for (const channelId of [1, undefined]) {
        const result = data(await read({ ...query, channelId }));
        const group = groupRow(result, 1);
        const included = channelId === undefined;
        const expectedRevenue = included ? '10450000.00' : affiliate.amount;
        assert.equal(result.financial.actualRevenue, expectedRevenue);
        assert.equal(group.financial.actualRevenue, expectedRevenue);
        assert.deepEqual(result.revenueByType, included ? [sponsorship, affiliate] : [affiliate]);
        assert.deepEqual(group.directFinancial, {
            actualCost: '500000.00', actualRevenue: sponsorship.amount, includedInTotals: included
        });
    }
});

test('reflects SCR-10 create, update and void operations without stale analytics totals', async () => {
    const target = { scopeType: 'PROJECT', projectId: 11 };
    const expense = data(await finance.createFinancialEntry(workspaceId, owner, 'EXPENSE', {
        ...target, entryType: 'STUDIO', amount: '100.25', occurredOn: '2028-05-01', memo: '분석 회귀 비용'
    }));
    const revenue = data(await finance.createFinancialEntry(workspaceId, admin, 'REVENUE', {
        ...target, entryType: 'OTHER', amount: '200.50', occurredOn: '2028-05-01', memo: '분석 회귀 수익'
    }));
    const query = { scopeType: 'PROJECT', projectId: 11, startDate: '2028-05-01', endDate: '2028-05-01' };
    let result = data(await read(query));
    assert.deepEqual(result.financial, {
        actualCost: '100.25', actualRevenue: '200.50', profit: '100.25',
        roi: '100.000000', revenueCostRatio: '2.000000'
    });
    assert.deepEqual(result.revenueByType, [{ revenueType: 'OTHER', amount: '200.50' }]);

    data(await finance.updateFinancialEntry(workspaceId, owner, 'EXPENSE', expense.entryId, {
        ...target, entryType: 'STUDIO', amount: '125.25', occurredOn: '2028-05-01', memo: null
    }));
    result = data(await read(query));
    assert.equal(result.financial.actualCost, '125.25');

    data(await finance.voidFinancialEntry(workspaceId, owner, 'EXPENSE', expense.entryId));
    result = data(await read(query));
    assert.equal(result.financial.actualCost, '0.00');
    assert.equal(result.financial.actualRevenue, '200.50');
    data(await finance.voidFinancialEntry(workspaceId, owner, 'REVENUE', revenue.entryId));
    assert.equal(data(await read(query)).financial.actualRevenue, '0.00');
});

test('uses the primary Project once and exposes partial, unavailable and failed publication states', async () => {
    const group = data(await read({ scopeType: 'PROJECT_GROUP', projectGroupId: 1, startDate: '2000-01-01', endDate: '2000-01-01' }));
    assert.equal(group.contentMetrics.cumulative.viewCount, 170000);
    assert.equal(group.publicationSync.length, 3);

    const project = projects.readProject(workspaceId, 11);
    assert.ok(project);
    const original = project.videoContents[0];
    const current = original.publications.find(item => item.lifecycleStatus === 'CURRENT');
    assert.ok(current?.performance);
    const failedCurrent = {
        ...current,
        performance: {
            ...current.performance,
            syncStatus: 'ERROR',
            lastAttemptedAt: '2033-03-01T09:00:00+09:00',
            lastErrorMessage: 'YouTube API 할당량 제한'
        }
    };
    const missingCurrent = {
        ...current,
        publicationId: 9901,
        channelId: 2,
        channelName: 'YMS Shorts',
        youtubeVideoId: 'analytics01A',
        youtubeVideoUrl: 'https://www.youtube.com/watch?v=analytics01A',
        revenueOption: 'DISABLED',
        appliedRate: '0.000000',
        createdAt: '2033-03-01T08:00:00+09:00',
        performance: null,
        statusHistory: []
    };
    projects.replaceVideoContent(original.videoContentId, {
        ...original,
        publications: [...original.publications.map(item => item.publicationId === current.publicationId ? failedCurrent : item), missingCurrent]
    });
    try {
        const partial = data(await read({ scopeType: 'PROJECT', projectId: 11, startDate: '2000-01-01', endDate: '2000-01-01' }));
        assert.deepEqual(
            [partial.contentMetrics.current.completeness, partial.contentMetrics.current.includedPublicationCount, partial.contentMetrics.current.missingPublicationCount],
            ['PARTIAL', 1, 1]
        );
        assert.deepEqual(
            [partial.contentMetrics.cumulative.completeness, partial.contentMetrics.cumulative.includedPublicationCount, partial.contentMetrics.cumulative.missingPublicationCount],
            ['PARTIAL', 3, 1]
        );
        const failed = partial.publicationSync.find(item => item.publicationId === current.publicationId);
        const missing = partial.publicationSync.find(item => item.publicationId === missingCurrent.publicationId);
        assert.ok(failed && missing);
        assert.equal(failed.syncStatus, 'ERROR');
        assert.equal(failed.lastErrorMessage, 'YouTube API 할당량 제한');
        assert.equal(missing.syncStatus, null);
        assert.equal(missing.lastSuccessAt, null);
    } finally {
        projects.replaceVideoContent(original.videoContentId, original);
    }
});

test('does not add a completed Task again when SCR-11 moves from DRAFT to PAID', async () => {
    addTask({ workerAmount: '77.77', completedAt: '2034-07-01T10:00:00Z' });
    const query = { scopeType: 'PROJECT', projectId: 11, startDate: '2034-07-01', endDate: '2034-07-01' };
    const amount = async () => data(await read(query)).financial.actualCost;
    assert.equal(await amount(), '77.77');

    const draft = data(await settlements.createWorkspaceSettlement(workspaceId, owner, {
        periodStart: '2034-07-01', periodEnd: '2034-07-01', workerMemberId: 104
    }));
    assert.equal(await amount(), '77.77');
    const confirmed = data(await settlements.confirmWorkspaceSettlement(workspaceId, owner, draft.settlementId, { expectedVersion: draft.version }));
    assert.equal(await amount(), '77.77');
    const paid = data(await settlements.markWorkspaceSettlementPaid(workspaceId, owner, confirmed.settlementId, { expectedVersion: confirmed.version }));
    assert.equal(paid.status, 'PAID');
    assert.equal(await amount(), '77.77');
});

test('keeps deleted Project finance under deletion-time filters without counting its content or current Project total', async () => {
    projects.removeProject(12);
    const query = {
        scopeType: 'PROJECT', projectId: 12, channelId: 2, projectStatus: 'UPLOADED',
        startDate: '2026-09-01', endDate: '2026-10-12'
    };
    const deleted = data(await read(query));
    const row = projectRow(deleted, 12);
    assert.equal(row.deleted, true);
    assert.equal(row.archived, true);
    assert.deepEqual(row.financial, {
        actualCost: '450000.00', actualRevenue: '150000.00', profit: '-300000.00',
        roi: '-66.666667', revenueCostRatio: '0.333333'
    });
    assert.equal(row.contentMetrics, null);
    assert.equal(deleted.publicationSync.length, 0);

    const grouped = data(await read({ ...query, scopeType: 'PROJECT_GROUP', projectGroupId: 1 }));
    const groupedRow = groupRow(grouped, 1);
    assert.equal(grouped.financial.actualCost, '450000.00');
    assert.equal(grouped.financial.actualRevenue, '150000.00');
    assert.equal(groupedRow.directFinancial.includedInTotals, false);
    assert.equal(grouped.projects.filter(item => item.projectGroupId === 1 && !item.deleted).length, 0);

    const withoutChannel = data(await read({
        scopeType: 'PROJECT_GROUP', projectGroupId: 1, projectStatus: 'UPLOADED',
        startDate: '2026-09-01', endDate: '2026-10-12'
    }));
    assert.equal(withoutChannel.financial.actualCost, '950000.00');
    assert.equal(withoutChannel.financial.actualRevenue, '10150000.00');
    assert.equal(groupRow(withoutChannel, 1).directFinancial.includedInTotals, true);

    const afterDeletion = data(await targets());
    assert.ok(afterDeletion.projects.some(item => item.projectId === 12
        && item.deleted && item.archived && item.channelId === 2 && item.status === 'UPLOADED'));
});

test('resolves current Channel names and protects Project and publication references after regular deletion', async () => {
    const assignedChannel = data(await channels.createWorkspaceChannel(workspaceId, owner, {
        name: '분석 Project Channel 원본', description: '프로젝트 담당 Channel 회귀 검증',
        longFormRate: '1.000000', shortFormRate: '0.100000'
    }));
    const publicationChannel = data(await channels.createWorkspaceChannel(workspaceId, owner, {
        name: '분석 Publication Channel 원본', description: '게시물에만 연결된 Channel 회귀 검증',
        longFormRate: '2.000000', shortFormRate: '0.200000'
    }));
    const createdProject = data(await projectApi.createWorkspaceProject(workspaceId, {
        title: 'Channel 이력 분석 프로젝트', content: null,
        channelId: assignedChannel.channelId, projectGroupId: null,
        videoType: 'LONG', status: 'PLANNING', dueDate: null, plannedUploadDate: null
    }, ownerContext));
    const detail = data(await youtube.createProjectVideoContent(workspaceId, createdProject.projectId, {
        title: 'Channel 참조 보존 콘텐츠', videoType: 'LONG',
        initialPublication: {
            channelId: publicationChannel.channelId,
            youtubeVideo: 'RefChan0001',
            publishedAt: '2035-01-01T09:00:00+09:00',
            revenueOption: 'DISABLED'
        }
    }, ownerContext));
    const publication = detail.videoContents
        .find(content => content.title === 'Channel 참조 보존 콘텐츠')
        ?.publications.find(item => item.youtubeVideoId === 'RefChan0001');
    assert.ok(publication);

    const assignedNameAtDeletion = '분석 Project Channel 삭제 시점';
    const publicationCurrentName = '분석 Publication Channel 현재';
    data(await channels.updateWorkspaceChannel(workspaceId, owner, assignedChannel.channelId, {
        ...assignedChannel, name: assignedNameAtDeletion, active: true
    }));
    data(await channels.updateWorkspaceChannel(workspaceId, owner, publicationChannel.channelId, {
        ...publicationChannel, name: publicationCurrentName, active: true
    }));

    const active = data(await read({ scopeType: 'PROJECT', projectId: createdProject.projectId }));
    assert.equal(projectRow(active, createdProject.projectId).channelName, assignedNameAtDeletion);
    assert.equal(
        active.publicationSync.find(item => item.publicationId === publication.publicationId)?.channelName,
        publicationCurrentName
    );
    assert.equal(
        (await channels.deleteWorkspaceChannel(workspaceId, owner, publicationChannel.channelId)).errorCode,
        'CHANNEL_IN_USE'
    );

    data(await projectApi.deleteWorkspaceProject(
        workspaceId,
        createdProject.projectId,
        ownerContext
    ));
    data(await channels.updateWorkspaceChannel(workspaceId, owner, assignedChannel.channelId, {
        ...assignedChannel, name: '분석 Project Channel 삭제 후', active: true
    }));
    data(await channels.updateWorkspaceChannel(workspaceId, owner, publicationChannel.channelId, {
        ...publicationChannel, name: '분석 Publication Channel 삭제 후', active: true
    }));

    const deleted = data(await read({ scopeType: 'PROJECT', projectId: createdProject.projectId }));
    const deletedRow = projectRow(deleted, createdProject.projectId);
    assert.equal(deletedRow.deleted, true);
    assert.equal(deletedRow.channelName, assignedNameAtDeletion);
    assert.equal(deleted.publicationSync.length, 0);
    assert.equal(
        (await channels.deleteWorkspaceChannel(workspaceId, owner, assignedChannel.channelId)).errorCode,
        'CHANNEL_IN_USE'
    );
    assert.equal(
        (await channels.deleteWorkspaceChannel(workspaceId, owner, publicationChannel.channelId)).errorCode,
        'CHANNEL_IN_USE'
    );
    const targetData = data(await targets());
    assert.ok(targetData.channels.some(item => item.channelId === assignedChannel.channelId));
    assert.ok(targetData.projects.some(item => (
        item.projectId === createdProject.projectId
        && item.deleted
        && item.channelId === assignedChannel.channelId
    )));
});
