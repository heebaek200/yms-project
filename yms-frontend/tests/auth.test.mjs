import assert from 'node:assert/strict';
import { after, beforeEach, test } from 'node:test';
import { createServer } from 'vite';

const vite = await createServer({ configFile: false, server: { middlewareMode: true, ws: false }, appType: 'custom' });
after(() => vite.close());
const auth = await vite.ssrLoadModule('/src/auth/session.ts');
const store = await vite.ssrLoadModule('/src/auth/authStorage.ts');
const { apiClient } = await vite.ssrLoadModule('/src/api/client.ts');
const user = { userId: 1, sessionContext: 'first', accessToken: 'old', tokenType: 'Bearer' };
const reply = data => Response.json({ success: true, data });
const expired = () => Response.json({ success: false, errorCode: 'UNAUTHORIZED_SESSION' }, { status: 401 });
const denied = config => Promise.reject({
    isAxiosError: true, config, response: { status: 401, data: {
        success: false, errorCode: 'UNAUTHORIZED_SESSION', message: 'expired', errors: null
    } }
});

beforeEach(async t => {
    for (const name of ['localStorage', 'sessionStorage']) {
        const items = new Map();
        Object.defineProperty(globalThis, name, { configurable: true, value: {
            items, getItem: key => items.get(key) ?? null, setItem: (k, v) => items.set(k, v), removeItem: k => items.delete(k)
        } });
    }
    Object.defineProperty(navigator, 'locks', { configurable: true, value: {
        request: (key, ...args) => {
            assert.equal(key, 'yms-auth');
            return args.at(-1)({});
        }
    } });
    t.mock.method(globalThis, 'fetch', async () => expired());
    await auth.restore();
    assert.equal(store.current().phase, 'ready');
});

test('email signup only submits email and exposes Retry-After', async () => {
    fetch.mock.mockImplementation(async (_, options) => {
        assert.deepEqual(JSON.parse(options.body), { email: 'member@example.test' });
        return Response.json({ success: false, errorCode: 'AUTH_RATE_LIMITED' }, { status: 429, headers: { 'Retry-After': '48' } });
    });
    await assert.rejects(auth.authPost('signup', { email: 'member@example.test' }), { retryAfter: 48 });
    assert.equal(store.current().session, null);
});

test('login prepares issuance, keeps access token in memory and logs out only the original session', async () => {
    const start = localStorage.getItem(auth.REVISION);
    assert.match(start, /^[a-zA-Z0-9_-]{22}$/);
    fetch.mock.mockImplementation(async (url, options) => {
        if (url.endsWith('/session-issuance')) return reply({ issuanceToken: 'attempt' });
        if (url.endsWith('/logout')) {
            assert.equal(options.headers['X-YMS-Session-Context'], user.sessionContext);
            return new Response(null, { status: 204 });
        }
        assert.equal(options.headers['X-YMS-Session-Issuance'], 'attempt');
        assert.equal(localStorage.getItem('yms-auth-pending'), 'attempt');
        return reply(user);
    });
    await auth.changeSession('login', {});
    assert.deepEqual(store.current().session, user);
    assert.notEqual(localStorage.getItem(auth.REVISION), start);
    assert.deepEqual([...localStorage.items.keys()], [auth.REVISION]);
    assert.equal(sessionStorage.items.size, 0);
    await auth.changeSession('logout');
    assert.equal(store.current().session, null);
});

test('busy tab and obsolete revision never submit credentials', async () => {
    const normal = navigator.locks.request;
    navigator.locks.request = (_, opts, callback) => callback(null);
    await assert.rejects(auth.changeSession('login', {}), { code: 'BUSY' });
    navigator.locks.request = normal;
    localStorage.setItem(auth.REVISION, 'another');
    await assert.rejects(auth.changeSession('login', {}), { code: 'CHANGED' });
    await auth.restore();
    assert.ok(fetch.mock.calls.every(call => call.arguments[0] === '/api/auth/session'));
});

test('interrupted issuance is resolved before cookie restoration and retained on failure', async () => {
    localStorage.setItem('yms-auth-pending', 'pending');
    fetch.mock.mockImplementation(async () => { throw Error('offline'); });
    await auth.restore();
    assert.equal(store.current().phase, 'error');
    assert.equal(localStorage.getItem('yms-auth-pending'), 'pending');
    fetch.mock.mockImplementation(async (url, options) => {
        if (url.endsWith('/resolve')) {
            assert.equal(options.headers['X-YMS-Session-Issuance'], 'pending');
            return new Response(null, { status: 204 });
        }
        return reply(user);
    });
    await auth.restore();
    assert.equal(localStorage.getItem('yms-auth-pending'), null);
    assert.deepEqual(store.current().session, user);
});

test('401 refresh retries once with matching owner and fresh token', async () => {
    store.publish(user);
    fetch.mock.mockImplementation(async (_, options) => {
        assert.equal(options.headers['X-YMS-Session-Context'], user.sessionContext);
        return reply({ ...user, accessToken: 'fresh' });
    });
    const seen = [];
    await apiClient.get('/users/me/profile', { adapter: async config => {
        seen.push(config.headers.Authorization);
        return seen.length === 1 ? denied(config) : { config, data: {} };
    } });
    assert.deepEqual(seen, ['Bearer old', 'Bearer fresh']);
});

test('replacement session cannot receive an old retry or delayed response', async () => {
    store.publish(user);
    const other = { ...user, sessionContext: 'second' };
    fetch.mock.mockImplementation(async () => reply(other));
    let attempts = 0;
    await assert.rejects(apiClient.get('/users/me/profile', { adapter: config => {
        attempts++;
        return denied(config);
    } }));
    assert.equal(attempts, 1);
    await auth.restore();
    await assert.rejects(apiClient.get('/users/me/profile', { adapter: async config => {
        store.publish(user);
        return { config, data: {} };
    } }), /세션이 변경/);
});

test('an expired cookie discovered by a newly opened tab notifies other tabs exactly once', async () => {
    fetch.mock.mockImplementation(async () => reply(user));
    await auth.restore();
    const active = localStorage.getItem(auth.REVISION);
    const other = await vite.ssrLoadModule('/src/auth/session.ts?fresh-tab');
    fetch.mock.mockImplementation(async () => expired());
    await other.restore();
    const anonymous = localStorage.getItem(auth.REVISION);
    assert.notEqual(anonymous, active);
    await auth.restore();
    await other.restore();
    assert.equal(localStorage.getItem(auth.REVISION), anonymous);
    assert.equal(store.current().session, null);
});

test('a confirmation link cannot silently replace an authenticated account', async () => {
    store.publish(user);
    const count = fetch.mock.calls.length;
    await assert.rejects(auth.changeSession('signup/confirm', {}), { code: 'SIGNED_IN' });
    assert.equal(fetch.mock.calls.length, count);
    assert.equal(store.current().session, user);
});

test('same-tab signup carries only a validated invitation ID through email confirmation', async () => {
    const signup = await vite.ssrLoadModule('/src/auth/signup.ts');
    fetch.mock.mockImplementation(async url => {
        if (url.endsWith('/signup')) return reply(null);
        if (url.endsWith('/session-issuance')) return reply({ issuanceToken: 'attempt' });
        return reply(user);
    });
    await signup.requestSignup('member@example.test', '?invitationId=42&redirect=other');
    assert.doesNotMatch(JSON.stringify([...sessionStorage.items]), /member|redirect/);
    const confirmation = await vite.ssrLoadModule('/src/auth/signup.ts?mail');
    const path = await confirmation.confirmSignup({ name: '회원', password: 'example', token: 'a'.repeat(43) });
    assert.equal(path, '/workspaces?invitationId=42');
    assert.equal(sessionStorage.items.size, 0);
});

test('stale, malformed and expired signup destinations cannot carry over', async () => {
    const signup = await vite.ssrLoadModule('/src/auth/signup.ts');
    fetch.mock.mockImplementation(async () => reply(null));
    await signup.requestSignup('member@example.test', '?invitationId=42/other');
    assert.equal(signup.signupDestination(), '/');
    await signup.requestSignup('member@example.test', '?invitationId=42');
    assert.equal(signup.signupDestination(Date.now() + 31 * 60000), '/');
    await signup.requestSignup('member@example.test', '?invitationId=42');
    localStorage.setItem(auth.REVISION, 'c'.repeat(22));
    assert.equal(signup.signupDestination(), '/');
    assert.equal(sessionStorage.items.size, 0);
});

test('confirmation offers both choices without exposing a token or activating signup', async () => {
    const { createElement } = await import('react');
    const { renderToStaticMarkup } = await import('react-dom/server');
    const { SignupEntry } = await vite.ssrLoadModule('/src/components/auth/SignupForm.tsx');
    const token = 'a'.repeat(43);
    const render = email => renderToStaticMarkup(createElement(SignupEntry, {
        email, token, signOut: () => assert.fail('automatic logout')
    }));
    const signedIn = render('member@example.test');
    assert.match(signedIn, /현재 계정 유지/);
    assert.match(signedIn, /로그아웃 후 가입 계속/);
    assert.doesNotMatch(signedIn, /계정 활성화/);
    assert.ok(!signedIn.includes(token));
    const signedOut = render(undefined);
    assert.match(signedOut, /계정 활성화/);
    assert.ok(!signedOut.includes(token));
});

test('a delayed expiry cannot clear a newer browser revision', async () => {
    store.publish(user);
    const next = 'n'.repeat(22);
    fetch.mock.mockImplementation(async () => {
        localStorage.setItem(auth.REVISION, next);
        return expired();
    });
    assert.equal(await auth.refresh(user), false);
    assert.equal(localStorage.getItem(auth.REVISION), next);
    assert.equal(auth.sameSession(user), false);
});
