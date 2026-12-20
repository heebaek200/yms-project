import assert from 'node:assert/strict';
import { createInterface } from 'node:readline';
import { chromium } from 'playwright';
import { createServer } from 'vite';

const port = Number(process.argv[2]);
assert.ok(Number.isInteger(port) && port > 0 && port <= 65535);
const target = 'http://127.0.0.1:' + port;
const origin = 'http://localhost:5179';
const inbox = createInterface({ input: process.stdin });
const letters = inbox[Symbol.asyncIterator]();
const server = await createServer({
    configFile: false, logLevel: 'silent',
    server: { host: 'localhost', port: 5179, strictPort: true, hmr: false, proxy: {
        '/api': { target }, '/ws': { target, ws: true }
    } }
});
const button = (page, name) => page.getByRole('button', { name, exact: true });
// 테스트 프록시의 연결만 종료해 브라우저가 새 연결로 대화를 복구하는지 확인한다.
const connections = new Set();
server.httpServer.on('upgrade', (request, socket) => {
    if (request.url !== '/ws') return;
    connections.add(socket);
    socket.once('close', () => connections.delete(socket));
});
const visible = locator => locator.first().waitFor({ state: 'visible' });
let stage = 'startup';
let browser;

/** 테스트용 메일 수신함을 통해 가입하고 실제 동의와 프로필 화면을 완료한다. */
async function join(page, name) {
    stage = name + ' signup';
    await page.goto('/');
    await button(page, '회원가입').click();
    await page.locator('[name=email]').fill(name + '@example.test');
    await button(page, '가입 확인 메일 요청').click();
    await visible(page.getByText(/입력한 주소에서/));
    stage = name + ' mail';
    const link = await Promise.race([letters.next(), mailTimeout()]);
    assert.equal(new URL(link.value).origin, origin);
    await page.goto(link.value);
    await page.locator('[name=name]').fill(name);
    const password = crypto.randomUUID() + 'Aa1!';
    for (const field of ['password', 'repeat']) await page.locator('[name=' + field + ']').fill(password);
    await button(page, '계정 활성화').click();
    stage = name + ' consent';
    await visible(button(page, '동의하고 계속'));
    assert.equal(new URL(page.url()).hash.length, 0);
    const outdated = await page.evaluate(async () => {
        const { send } = await import('/src/api/rest/request.ts');
        return (await send('/auth/policy/accept', 'POST', { policyVersion: 'previous-v1' })).errorCode;
    });
    assert.equal(outdated, 'POLICY_VERSION_CHANGED');
    await page.reload();
    await page.getByRole('checkbox').nth(0).check();
    await page.getByRole('checkbox').nth(1).check();
    await button(page, '동의하고 계속').click();
    stage = name + ' profile';
    await page.locator('.role-option input').first().check();
    await button(page, '설정 저장').click();
    await visible(button(page, '+ 새 제작팀'));
    return password;
}

/** 메일 미수신 시 민감한 링크를 출력하지 않고 종료한다. */
function mailTimeout() {
    return new Promise((_, reject) => setTimeout(() => reject(new Error('mail timeout')), 12000).unref());
}

/** 업무 데이터 준비에도 로그인한 브라우저의 실제 API 모듈을 사용한다. */
async function call(page, module, method, ...args) {
    const result = await page.evaluate(async ([module, method, args]) => {
        const api = await import('/src/api/rest/' + module + '.ts');
        return api[method](...args);
    }, [module, method, args]);
    if (result.success === false) {
        stage = method + ' ' + result.errorCode;
        throw new Error('API');
    }
    return result.success ? result.data : result;
}

/** 데스크톱의 제작팀 소유자와 모바일 작업자가 동일한 프로젝트를 진행한다. */
async function scenario(owner, worker) {
    const password = await join(owner, 'producer');
    stage = 'create team';
    await button(owner, '+ 새 제작팀').click();
    await owner.getByRole('dialog').getByRole('textbox').first().fill('Pilot Studio');
    await button(owner, '제작팀 생성').click();
    await owner.waitForURL('**/dashboard');
    const [{ workspaceId: team }] = await call(owner, 'workspace', 'getWorkspaces');
    await call(owner, 'workspace', 'createWorkspaceMemberInvitation', team, 'editor@example.test');
    await join(worker, 'editor');
    stage = 'accept invitation';
    await button(worker, '수락').click();
    await button(worker, '제작팀 입장').click();
    await worker.waitForURL('**/dashboard');
    stage = 'assignment';
    const { myWorkspaceMemberId: member } = await call(worker, 'workspace', 'getSelf', team);
    const { channelId } = await call(owner, 'workspace', 'createWorkspaceChannel', team, null, { name: 'Channel' });
    const { taskTypeId } = await call(owner, 'workspace', 'createWorkspaceTaskType', team, null, { name: 'Pilot edit' });
    const { projectId } = await call(owner, 'projects', 'createWorkspaceProject', team, {
        channelId, title: 'Pilot episode', status: 'EDITING', videoType: 'LONG'
    }, { workspaceRole: 'OWNER' });
    const roster = await call(owner, 'projects', 'addProjectMembers', team, projectId, {
        workspaceMemberIds: [member], permissionLevel: 'EDIT'
    });
    const editor = roster.activeMembers.find(row => !row.isOwner);
    const today = new Date().toLocaleDateString('sv-SE', { timeZone: 'Asia/Seoul' });
    await call(owner, 'projects', 'createProjectTask', team, projectId, {
        taskTypeId, assigneeProjectMemberId: editor.projectMemberId, workerAmount: '7000.00',
        startDate: today, endDate: today, content: 'Cut intro'
    });
    stage = 'mobile schedule';
    await worker.reload();
    await visible(worker.locator('.scheduler-calendar__event-title').filter({ hasText: 'Pilot episode' }));
    stage = 'assignment notification';
    await worker.getByRole('button', { name: /^알림 [1-9]/ }).click();
    await visible(worker.getByRole('dialog').getByText('Pilot episode'));
    stage = 'mobile tasks';
    const url = '/projects/' + projectId;
    await worker.goto(url + '/tasks');
    await transition(worker, '작업 시작', 'PROGRESS');
    await transition(worker, '검토 요청', 'REVIEW');
    stage = 'approval';
    await owner.goto(url + '/tasks');
    await transition(owner, '완료 승인', 'COMPLETED');
    stage = 'chat';
    const chat = '/messenger?projectId=' + projectId;
    await Promise.all([owner.goto(chat), worker.goto(chat)]);
    await Promise.all([owner, worker].map(page => visible(page.getByLabel('메시지', { exact: true }))));
    for (const [sender, receiver, text] of [[owner, worker, 'First cut'], [worker, owner, 'Looks good']]) {
        stage = 'chat ' + text;
        await sender.getByLabel('메시지', { exact: true }).fill(text);
        await button(sender, '보내기').click();
        await visible(receiver.locator('[data-chat-message-id]').getByText(text, { exact: true }));
    }
    stage = 'chat reconnect';
    assert.ok(connections.size >= 2);
    const reopened = [owner, worker].map(page => recoveredChat(page, projectId));
    for (const socket of connections) socket.destroy();
    const [, receiverSocket] = await Promise.all(reopened);
    stage = 'chat live delivery';
    await owner.getByLabel('메시지', { exact: true }).fill('Reconnected');
    await Promise.all([
        receiverSocket.waitForEvent('framereceived', ({ payload }) => {
            const frame = payload.toString();
            return frame.includes('destination:/topic/projects/' + projectId + '\n') && frame.includes('Reconnected');
        }),
        visible(worker.locator('[data-chat-message-id]').getByText('Reconnected', { exact: true })),
        button(owner, '보내기').click()
    ]);
    await financialFlow(owner, worker, team, projectId, member, today);
    await accessFlow(owner, worker, team, projectId, editor.projectMemberId, password);
}

/** 방 구독 READY 이후 이력 조회와 화면 복구까지 완료된 새 소켓을 반환한다. */
async function recoveredChat(page, projectId) {
    const [socket, history] = await Promise.all([
        page.waitForEvent('websocket', socket => new URL(socket.url()).pathname === '/ws'),
        page.waitForResponse(r => new URL(r.url()).pathname === '/api/projects/' + projectId + '/messages'
            && r.request().method() === 'GET')
    ]);
    assert.ok(history.ok() && (await history.json()).success);
    await visible(page.locator('textarea:enabled').and(page.getByLabel('메시지', { exact: true })));
    return socket;
}

/** 상태 안내 범례와 실제 작업을 구분해 서버가 저장한 전이를 확인한다. */
async function transition(page, label, expected) {
    const [response] = await Promise.all([
        page.waitForResponse(r => r.url().endsWith('/status') && r.request().method() === 'PATCH'),
        button(page, label).click()
    ]);
    const status = (await response.json()).data.task.status;
    stage = 'task ' + status + ' expected ' + expected;
    assert.equal(status, expected);
}

/** 읽기 전용 전환과 참여 종료 후 직접 진입에서 콘텐츠를 다시 노출하지 않는다. */
async function accessFlow(owner, worker, team, projectId, participant, password) {
    stage = 'view only';
    const url = '/projects/' + projectId + '/videos';
    await call(owner, 'projects', 'updateProjectMemberPermission', team, projectId, participant, 'VIEW');
    await worker.goto(url);
    await visible(worker.locator('.project-video-content').filter({ hasText: 'public00001' }));
    assert.equal(await button(worker, '성과 동기화').count(), 0);
    stage = 'revoke';
    const context = { workspaceRole: 'OWNER' };
    const project = await call(owner, 'projects', 'getWorkspaceProject', team, projectId, context);
    await call(owner, 'projects', 'updateWorkspaceProjectStatus', team, projectId, 'UPLOADED', context, project.version);
    await call(owner, 'projects', 'removeProjectMember', team, projectId, participant);
    await deniedProject(worker, projectId, 403, 'FORBIDDEN_PROJECT_ACCESS',
        () => worker.evaluate(() => window.dispatchEvent(new Event('focus'))));
    stage = 'revoked direct link';
    await deniedProject(worker, projectId, 403, 'FORBIDDEN_PROJECT_ACCESS');
    stage = 'cross workspace';
    const { workspaceId: other } = await call(owner, 'workspace', 'createWorkspace', { name: 'Second Studio' });
    const { channelId } = await call(owner, 'workspace', 'createWorkspaceChannel', other, null, { name: 'Other' });
    const outside = await call(owner, 'projects', 'createWorkspaceProject', other, {
        channelId, title: 'Private episode', status: 'EDITING', videoType: 'LONG'
    }, context);
    await deniedProject(worker, outside.projectId, 404, 'PROJECT_NOT_FOUND');
    stage = 'admin';
    const { myWorkspaceMemberId } = await call(worker, 'workspace', 'getSelf', team);
    await call(owner, 'workspace', 'updateWorkspaceMemberRole', team, myWorkspaceMemberId, 'ADMIN', null, 'MEMBER');
    const [analytics] = await Promise.all([
        worker.waitForResponse(r => new URL(r.url()).pathname === '/api/workspaces/' + team + '/analytics'),
        worker.goto('/analytics')
    ]);
    assert.equal(analytics.status(), 200);
    const { financial } = (await analytics.json()).data;
    const summary = worker.getByRole('region', { name: '재무 요약' });
    for (const [label, value, expected] of [['실제 비용', financial.actualCost, 8000], ['실제 수익', financial.actualRevenue, 9000]]) {
        assert.equal(Number(value), expected);
        const card = summary.getByRole('article').filter({ hasText: label });
        await visible(card.getByText(expected.toLocaleString('ko-KR') + '원', { exact: true }));
    }
    stage = 'tab logout';
    const tab = await worker.context().newPage();
    await tab.goto('/workspaces');
    await visible(button(tab, '로그아웃'));
    await worker.goto('/workspaces');
    await button(worker, '로그아웃').click();
    await visible(tab.locator('.login-form input[type=email]'));
    stage = 'switch account';
    await tab.locator('input[type=email]').fill('producer@example.test');
    await tab.locator('input[type=password]').fill(password);
    await tab.locator('.login-form button[type=submit]').click();
    await visible(worker.getByText('Second Studio', { exact: true }));
    const teams = await call(worker, 'workspace', 'getWorkspaces');
    assert.equal(teams.length, 2);
    assert.ok(teams.every(item => item.myRole === 'OWNER'));
}

/** 다른 제작팀과 참여 종료 프로젝트는 상세 API와 화면 모두에서 확인한다. */
async function deniedProject(page, id, expectedStatus, expectedCode, trigger = () => page.goto('/projects/' + id + '/videos')) {
    // 포커스 복귀 직후 문서를 다시 열 때 취소된 이전 요청의 헤더를 검사하지 않는다.
    const [request] = await Promise.all([
        page.waitForEvent('requestfinished', r => r.method() === 'GET' && r.url().endsWith('/api/projects/' + id)),
        trigger()
    ]);
    const denied = await request.response();
    assert.equal(denied.status(), expectedStatus);
    assert.equal((await denied.json()).errorCode, expectedCode);
    await page.waitForURL('**/projects');
    await visible(page.getByRole('heading', { name: '프로젝트', exact: true }));
    assert.equal(await page.locator('.project-video-content').count(), 0);
    assert.doesNotMatch(await page.locator('body').innerText(), /Private episode|public00001|offline0001/);
}

/** 같은 버전의 확정·지급을 재요청해도 한 건의 지급만 남아야 한다. */
async function financialFlow(owner, worker, team, projectId, member, today) {
    stage = 'settlement';
    const scope = { scopeType: 'PROJECT', projectId };
    for (const [kind, amount] of [['EXPENSE', '1000.00'], ['REVENUE', '9000.00']]) {
        await call(owner, 'finance', 'createFinancialEntry', team, null, kind, {
            ...scope, occurredOn: today, entryType: 'OTHER', amount
        });
    }
    const draft = await call(owner, 'settlements', 'createWorkspaceSettlement', team, null, {
        workerMemberId: member, periodStart: today, periodEnd: today
    });
    let latest = draft;
    for (const method of ['confirmWorkspaceSettlement', 'markWorkspaceSettlementPaid']) {
        const params = [team, null, draft.settlementId, { expectedVersion: latest.version }];
        latest = await call(owner, 'settlements', method, ...params);
        const repeated = await owner.evaluate(async ([method, params]) => {
            const api = await import('/src/api/rest/settlements.ts');
            const result = await api[method](...params);
            return result.success ? result.data.version : result.errorCode;
        }, [method, params]);
        assert.ok(repeated === latest.version || ['SETTLEMENT_VERSION_CONFLICT', 'SETTLEMENT_NOT_DRAFT',
            'SETTLEMENT_NOT_CONFIRMED'].includes(repeated));
    }
    assert.equal(latest.status, 'PAID');
    stage = 'personal settlement';
    await worker.goto('/my/settlements');
    await visible(worker.getByText(/지급 완료 금액.*7,000/));
    const list = await call(worker, 'settlements', 'listMySettlements', team, {});
    assert.equal(list.items.length, 1);
    assert.equal(list.items[0].settlementId, draft.settlementId);
    const report = await call(owner, 'finance', 'getWorkspaceAnalytics', team, null, scope);
    assert.equal(Number(report.financial.actualCost), 8000);
    assert.equal(Number(report.financial.actualRevenue), 9000);
    const personal = () => call(worker, 'settlements', 'getMySettlement', team, draft.settlementId);
    const paid = await personal();
    assert.equal(paid.status, 'PAID');
    await owner.goto('/projects/' + projectId + '/videos');
    for (const [video, expected] of [['public00001', '42'], ['offline0001', '확인 필요']]) {
        stage = 'video ' + video;
        await button(owner, '콘텐츠 추가').click();
        await owner.locator('#video-content-title').fill(video);
        await owner.getByPlaceholder('YouTube URL 또는 11자리 영상 ID').fill(video);
        await button(owner, '콘텐츠와 동영상 추가').click();
        const card = owner.locator('.project-video-content').filter({ hasText: video });
        await visible(card.getByText('미집계', { exact: true }));
        await button(card, '성과 동기화').click();
        if (video === 'public00001') {
            const metrics = card.locator('.project-publication__metrics strong');
            await visible(metrics.first().filter({ hasText: /^42$/ }));
            assert.deepEqual(await metrics.allTextContents(), ['42', '0', '미집계']);
        } else {
            await visible(card.getByText(expected));
            await owner.goto('/messenger?projectId=' + projectId);
            await owner.getByLabel('메시지', { exact: true }).fill('After quota');
            await button(owner, '보내기').click();
            await visible(owner.locator('[data-chat-message-id]').getByText('After quota', { exact: true }));
        }
        const after = await call(owner, 'finance', 'getWorkspaceAnalytics', team, null, scope);
        assert.deepEqual(after.financial, report.financial);
        assert.deepEqual(await personal(), paid);
    }
}

try {
    await server.listen();
    browser = await chromium.launch({ channel: process.platform === 'win32' ? 'chrome' : undefined });
    const pages = [];
    for (const mobile of [false, true]) {
        const context = await browser.newContext({ baseURL: origin, timezoneId: 'Asia/Seoul',
            viewport: mobile ? { width: 390, height: 844 } : { width: 1440, height: 900 },
            isMobile: mobile, hasTouch: mobile });
        context.setDefaultTimeout(10000);
        const page = await context.newPage();
        pages.push(page);
    }
    await scenario(...pages);
    console.log('Browser release OK');
} catch (error) {
    // Playwright의 원본 예외에는 인증 URL이나 입력값이 포함될 수 있다.
    console.error('Browser release failed', stage, error.name, error.stack?.match(/release\.mjs:\d+/)?.[0]);
    process.exitCode = 1;
} finally {
    inbox.close();
    process.stdin.destroy();
    await browser?.close();
    await server.close();
}
