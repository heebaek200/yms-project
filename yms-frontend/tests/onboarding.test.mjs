import assert from 'node:assert/strict';
import { after, test } from 'node:test';
import { createServer } from 'vite';

const vite = await createServer({ configFile: false, server: { middlewareMode: true, ws: false }, appType: 'custom' });
after(() => vite.close());
const { signup } = await vite.ssrLoadModule('/src/api/auth/signup.ts');
const { login } = await vite.ssrLoadModule('/src/api/auth/login.ts');
const { getProfile, updateProfile } = await vite.ssrLoadModule('/src/api/users/profile.ts');
const { createWorkspace, getWorkspaces } = await vite.ssrLoadModule('/src/api/workspaces/workspaces.ts');
const { findActiveWorkspaceMemberByUserId } = await vite.ssrLoadModule('/src/api/workspaces/members.ts');
const { createWorkspaceMemberInvitation } = await vite.ssrLoadModule('/src/api/workspaces/memberInvitations.ts');
const { acceptWorkspaceInvitation, getPendingWorkspaceInvitations } = await vite.ssrLoadModule('/src/api/workspaces/invitations.ts');

function data(response) {
    assert.equal(response.success, true, response.message);
    return response.data;
}

test('an invited account keeps its own profile and membership when signing in again', async () => {
    const password = crypto.randomUUID();
    const invitation = data(await createWorkspaceMemberInvitation(1, 'YMS Media Team', 8, ' invited@example.test ', '초대자', 'OWNER'));
    const first = data(await signup({ email: ' INVITED@EXAMPLE.TEST ', name: '가입 사용자', password }));
    const other = data(await signup({ email: 'other@example.test', name: '다른 사용자', password }));
    assert.notEqual(first.userId, other.userId);
    assert.equal(first.profileSetupRequired, true);
    assert.equal(data(await getProfile(first)).name, '가입 사용자');
    assert.deepEqual(data(await getWorkspaces(first.userId)), []);
    assert.deepEqual(data(await getPendingWorkspaceInvitations(other.email)), []);
    assert.equal((await acceptWorkspaceInvitation(invitation.invitationId, other)).errorCode, 'FORBIDDEN_WORKSPACE_INVITATION');

    const profile = data(await updateProfile(first, { name: '설정한 사용자', roles: ['EDITOR'] }));
    const account = { ...first, ...profile, profileSetupRequired: false };
    assert.equal(data(await getPendingWorkspaceInvitations(first.email))[0].invitationId, invitation.invitationId);
    const accepted = data(await acceptWorkspaceInvitation(invitation.invitationId, account));
    assert.equal(accepted.workspace.myRole, 'MEMBER');
    assert.deepEqual(data(await getPendingWorkspaceInvitations(first.email)), []);

    const signedIn = data(await login({ email: ' Invited@EXAMPLE.test ', password }));
    assert.equal(signedIn.userId, first.userId);
    assert.equal(signedIn.name, profile.name);
    assert.deepEqual(signedIn.roles, ['EDITOR']);
    assert.equal(signedIn.profileSetupRequired, false);
    assert.deepEqual(data(await getWorkspaces(signedIn.userId)).map(({ workspaceId, myRole }) => [workspaceId, myRole]), [[1, 'MEMBER']]);
    assert.deepEqual(data(await getWorkspaces(other.userId)), []);
    assert.equal(data(await getProfile(other)).name, '다른 사용자');
    assert.equal(findActiveWorkspaceMemberByUserId(1, first.userId).name, profile.name);
    assert.equal((await login({ email: first.email, password: crypto.randomUUID() })).errorCode, 'INVALID_CREDENTIALS');
});

test('canonical duplicate registrations and new team ownership use account identity', async () => {
    const registration = { email: 'owner@example.test', name: '제작팀 소유자', password: crypto.randomUUID() };
    const registrations = await Promise.all([signup(registration), signup({ ...registration, email: ' OWNER@EXAMPLE.TEST ' })]);
    const winners = registrations.filter(response => response.success);
    assert.equal(winners.length, 1);
    assert.equal(registrations.find(response => !response.success).errorCode, 'DUPLICATE_EMAIL');
    const owner = winners[0].data;
    const workspace = data(await createWorkspace({ name: '새 제작팀' }, owner));
    assert.equal(findActiveWorkspaceMemberByUserId(workspace.workspaceId, owner.userId).workspaceRole, 'OWNER');
    assert.deepEqual(data(await getWorkspaces(owner.userId)), [workspace]);
    assert.ok(data(await getWorkspaces(24601)).every(team => team.workspaceId !== workspace.workspaceId));
    assert.equal((await signup({ ...registration, email: 'long-name@example.test', name: '가'.repeat(51) })).errors[0].field, 'name');
});
