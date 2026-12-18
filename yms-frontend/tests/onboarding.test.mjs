import assert from 'node:assert/strict';
import { after, test } from 'node:test';
import { createServer } from 'vite';

const vite = await createServer({ configFile: false, server: { middlewareMode: true, ws: false }, appType: 'custom' });
after(() => vite.close());
const { createWorkspace, getWorkspaces } = await vite.ssrLoadModule('/src/api/workspaces/workspaces.ts');
const { findActiveWorkspaceMemberByUserId } = await vite.ssrLoadModule('/src/api/workspaces/members.ts');
const { createWorkspaceMemberInvitation } = await vite.ssrLoadModule('/src/api/workspaces/memberInvitations.ts');
const { acceptWorkspaceInvitation, getPendingWorkspaceInvitations } = await vite.ssrLoadModule('/src/api/workspaces/invitations.ts');
function data(response) {
    assert.equal(response.success, true, response.message);
    return response.data;
}

test('an invited account receives the membership with its own profile', async () => {
    const invitation = data(await createWorkspaceMemberInvitation(1, 'YMS Media Team', 8, ' invited@example.test ', '테스트 사용자', 24601));
    const first = { userId: 100001, email: 'invited@example.test', name: '설정한 사용자', roles: ['EDITOR'] };
    const other = { userId: 100002, email: 'other@example.test', name: '다른 사용자', roles: ['EDITOR'] };
    assert.deepEqual(data(await getWorkspaces(first.userId)), []);
    assert.deepEqual(data(await getPendingWorkspaceInvitations(other.email)), []);
    assert.equal((await acceptWorkspaceInvitation(invitation.invitationId, other)).errorCode, 'FORBIDDEN_WORKSPACE_INVITATION');

    assert.equal(data(await getPendingWorkspaceInvitations(first.email))[0].invitationId, invitation.invitationId);
    const accepted = data(await acceptWorkspaceInvitation(invitation.invitationId, first));
    assert.equal(accepted.workspace.myRole, 'MEMBER');
    assert.deepEqual(data(await getPendingWorkspaceInvitations(first.email)), []);

    assert.deepEqual(data(await getWorkspaces(first.userId)).map(({ workspaceId, myRole }) => [workspaceId, myRole]), [[1, 'MEMBER']]);
    assert.deepEqual(data(await getWorkspaces(other.userId)), []);
    assert.equal(findActiveWorkspaceMemberByUserId(1, first.userId).name, first.name);
});

test('new team ownership uses account identity', async () => {
    const owner = { userId: 100003, email: 'owner@example.test', name: '제작팀 소유자', roles: ['CREATOR'] };
    const workspace = data(await createWorkspace({ name: '새 제작팀' }, owner));
    assert.equal(findActiveWorkspaceMemberByUserId(workspace.workspaceId, owner.userId).workspaceRole, 'OWNER');
    assert.deepEqual(data(await getWorkspaces(owner.userId)), [workspace]);
    assert.ok(data(await getWorkspaces(24601)).every(team => team.workspaceId !== workspace.workspaceId));
});
