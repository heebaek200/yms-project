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
const auth = await vite.ssrLoadModule('/src/auth/authStorage.ts');
const otherTabAuth = await vite.ssrLoadModule('/src/auth/authStorage.ts?other-tab');
const reloadedAuth = await vite.ssrLoadModule('/src/auth/authStorage.ts?reloaded-tab');

function data(response) {
    assert.equal(response.success, true, response.message);
    return response.data;
}

test('an invited account keeps its own profile and membership when signing in again', async () => {
    const password = crypto.randomUUID();
    const invitation = data(await createWorkspaceMemberInvitation(1, 'YMS Media Team', 8, ' invited@example.test ', '테스트 사용자', 24601));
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

function browserStorage() {
    const entries = new Map();
    return {
        getItem: key => entries.get(key) ?? null,
        setItem: (key, value) => entries.set(key, String(value)),
        removeItem: key => entries.delete(key)
    };
}

function mockBrowserStorage(t) {
    const sharedStorage = browserStorage();
    for (const [key, value] of Object.entries({ localStorage: sharedStorage, sessionStorage: browserStorage() })) {
        const previous = Object.getOwnPropertyDescriptor(globalThis, key);
        Object.defineProperty(globalThis, key, { configurable: true, value });
        t.after(() => {
            if (previous) Object.defineProperty(globalThis, key, previous);
            else Reflect.deleteProperty(globalThis, key);
        });
    }
    return sharedStorage;
}

function storedSession({ accessToken, tokenType, ...user }) {
    return { accessToken, tokenType, user };
}

test('a browser-wide demo session uses the latest profile across tabs and expires on logout', async t => {
    mockBrowserStorage(t);
    const demo = {
        accessToken: 'mock-access-token', tokenType: 'Bearer',
        user: { userId: 24601, email: 'test@test.com', name: '변경한 데모 사용자', roles: ['WRITER'], profileSetupRequired: false }
    };
    auth.saveStoredAuth(demo);
    assert.deepEqual(otherTabAuth.loadStoredAuth(), demo);
    assert.deepEqual(data(await getProfile(demo.user)).roles, ['WRITER']);
    otherTabAuth.clearStoredAuth();
    assert.equal(auth.loadStoredAuth(), null);
});

test('a new Mock session is private to its tab and disappears when the page context is replaced', async t => {
    const sharedStorage = mockBrowserStorage(t);
    const registration = { email: 'tab-owner@example.test', name: '탭 사용자', password: crypto.randomUUID() };
    const account = storedSession(data(await signup(registration)));
    auth.saveStoredAuth(account);
    const signal = sharedStorage.getItem(auth.AUTH_SESSION_CHANGE_KEY);
    assert.equal(sharedStorage.getItem(auth.AUTH_STORAGE_KEY), null);
    assert.equal(otherTabAuth.loadStoredAuth(), null);
    assert.equal(reloadedAuth.getStoredAuthorization(), null);
    assert.deepEqual(auth.loadStoredAuth(), account);
    assert.equal(sharedStorage.getItem(auth.AUTH_SESSION_CHANGE_KEY), signal);

    auth.clearStoredAuth();
    assert.equal(auth.loadStoredAuth(), null);
    auth.saveStoredAuth(storedSession(data(await login(registration))));
    assert.equal(auth.loadStoredAuth().user.userId, account.user.userId);
    assert.equal(otherTabAuth.loadStoredAuth(), null);
    otherTabAuth.clearStoredAuth();
    assert.equal(auth.loadStoredAuth(), null);
});

test('signup returns a connection hint when secure-context crypto is unavailable', async t => {
    const password = crypto.randomUUID();
    t.mock.getter(globalThis, 'crypto', () => ({}));
    const response = await signup({ email: 'remote-http@example.test', name: '접속 확인', password });
    assert.equal(response.errorCode, 'MOCK_SECURE_CONTEXT_REQUIRED');
    assert.match(response.message, /localhost 또는 HTTPS/);
});
