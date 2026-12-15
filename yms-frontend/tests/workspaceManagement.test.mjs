import assert from 'node:assert/strict';
import { after, test } from 'node:test';
import { createServer } from 'vite';

const vite = await createServer({
    configFile: false,
    server: { middlewareMode: true, ws: false },
    appType: 'custom'
});
after(() => vite.close());
const {
    createWorkspaceMemberInvitation, getInvitationEmailError, getWorkspaceSentInvitationPage
} = await vite.ssrLoadModule('/src/api/workspaces/memberInvitations.ts');
const { addMockWorkspaceInvitation } = await vite.ssrLoadModule('/src/api/workspaces/workspaceInvitationStore.ts');

test('발송 초대는 유효한 대기 건을 먼저 필터링하고 동시 발송 건을 ID 역순으로 페이징한다', async () => {
    const records = Array.from({ length: 22 }, (_, index) => addMockWorkspaceInvitation({
        workspaceId: 1,
        workspaceName: 'YMS Media Team',
        activeProjectCount: 8,
        email: `page-${index}@filter.test`,
        inviterName: '테스트 사용자',
        status: 'PENDING',
        sentAt: '2026-01-01T00:00:00Z',
        expiresAt: new Date(Date.now() + (index === 21 ? -1 : 1) * 86_400_000).toISOString(),
        respondedAt: null
    }));
    const keyword = ' @FILTER.test ';
    const [first, last, expired] = await Promise.all([
        getWorkspaceSentInvitationPage(1, { keyword }, 24601),
        getWorkspaceSentInvitationPage(1, { keyword, page: 10 }, 24603),
        getWorkspaceSentInvitationPage(1, { keyword, status: 'EXPIRED' }, 24601)
    ]);
    assert.equal(first.data.totalCount, 21);
    assert.equal(first.data.items.length, 20);
    assert.equal(first.data.items[0].invitationId, records[20].invitationId);
    assert.equal(last.data.page, 2);
    assert.deepEqual(last.data.items.map(item => item.invitationId), [records[0].invitationId]);
    assert.deepEqual(expired.data.items.map(item => item.invitationId), [records[21].invitationId]);
});

test('발송 초대 목록은 일반 멤버와 탈퇴 멤버의 접근 및 잘못된 조건을 차단한다', async () => {
    const results = await Promise.all([
        getWorkspaceSentInvitationPage(1, {}, 24604),
        getWorkspaceSentInvitationPage(1, {}, 24605),
        getWorkspaceSentInvitationPage(1, { status: 'INVALID' }, 24601),
        getWorkspaceSentInvitationPage(1, { size: 0 }, 24601)
    ]);
    assert.deepEqual(results.map(result => result.errorCode), [
        'FORBIDDEN_WORKSPACE_ADMIN', 'FORBIDDEN_WORKSPACE_ACCESS',
        'INVALID_FILTER_OPTION', 'INVALID_INPUT_VALUE'
    ]);
    assert.ok(results.every(result => !result.success && !result.data));
});

test('멤버 초대에서 형식·활동 중·대기 중 오류만 이메일에 연결하고 권한 오류는 폼에 남긴다', async () => {
    const invite = (email, role = 'OWNER') =>
        createWorkspaceMemberInvitation(1, 'YMS Media Team', 8, email, '테스트 사용자', role);
    assert.equal((await invite('pending@example.test')).success, true);
    const [invalid, active, pending, denied] = await Promise.all([
        invite('invalid'), invite('test@test.com'), invite(' PENDING@example.test '), invite('test@test.com', 'MEMBER')
    ]);
    assert.equal(getInvitationEmailError(invalid), invalid.errors[0].reason);
    for (const result of [active, pending]) {
        assert.equal(result.success, false);
        assert.equal(getInvitationEmailError(result), result.message);
    }
    for (const errorCode of ['ALREADY_WORKSPACE_MEMBER', 'PENDING_INVITATION_EXISTS']) {
        assert.equal(getInvitationEmailError({ ...pending, errorCode }), pending.message);
    }
    assert.equal(denied.success, false);
    assert.equal(getInvitationEmailError(denied), undefined);
});
