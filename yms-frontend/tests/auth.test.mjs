import assert from 'node:assert/strict';
import { after, beforeEach, test } from 'node:test';
import { createServer } from 'vite';
import { EventEmitter } from 'node:events';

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

test('로그인 입력란은 필수 문구 없이 이름만 표시하고 브라우저 필수 검증을 유지한다', async () => {
    const { createElement } = await import('react');
    const { renderToStaticMarkup } = await import('react-dom/server');
    const { default: LoginForm } = await vite.ssrLoadModule('/src/components/auth/LoginForm.tsx');
    const html = renderToStaticMarkup(createElement(LoginForm));
    assert.match(html, /<label for="login-email">이메일<\/label>/);
    assert.match(html, /<label for="login-password">비밀번호<\/label>/);
    assert.equal(html.match(/<input [^>]*required/g)?.length, 2);
});

const google = await vite.ssrLoadModule('/src/auth/google.ts');
const attemptId = 'a'.repeat(22);
const googleAttempt = () => ({
    attemptId, revision: localStorage.getItem(auth.REVISION), expiresAt: Date.now() + 600000, invitation: ''
});
const authorizationUrl = 'https://accounts.google.com/o/oauth2/v2/auth?state=example';

test('the development proxy removes Google callback parameters only after forwarding fails', async () => {
    const { default: config } = await import('../vite.config.ts');
    const proxy = new EventEmitter();
    config.server.proxy['^/api(?:/|$)'].configure(proxy);
    const request = { url: '/api/auth/google/callback?code=example&state=example' };
    proxy.emit('error', new Error('offline'), request);
    assert.equal(request.url, '/api/auth/google/callback');
});

function googleBrowser(t, search = '') {
    const location = { pathname: '/', search, assign: t.mock.fn() };
    Object.defineProperty(globalThis, 'location', { configurable: true, value: location });
    t.after(() => { delete globalThis.location; });
    return { location, history: { replaceState: t.mock.fn() } };
}

test('Google returns to the inviting tab and duplicate effects share one completion', async t => {
    const browser = googleBrowser(t, '?invitationId=42');
    const revision = localStorage.getItem(auth.REVISION);
    let calls = 0;
    fetch.mock.mockImplementation(async (path, options) => {
        if (path.endsWith('/session-issuance')) return reply({ issuanceToken: 'test' });
        assert.equal(options.headers['X-YMS-Auth-Revision'], revision);
        if (path.endsWith('/google/start')) return reply({ attemptId, authorizationUrl });
        assert.equal(path, '/api/auth/google/complete');
        assert.equal(options.headers['X-YMS-Session-Issuance'], 'test');
        assert.deepEqual(JSON.parse(options.body), { attemptId, invitationId: 42 });
        calls++;
        return reply(user);
    });
    await google.startGoogle(false);
    assert.deepEqual(browser.location.assign.mock.calls[0].arguments, [authorizationUrl]);
    assert.ok(!JSON.stringify([...sessionStorage.items]).includes('state='));
    browser.location.search = '?google=complete';
    const { attempt } = google.readGoogleReturn(browser);
    assert.equal(browser.history.replaceState.mock.calls[0].arguments[2], '/workspaces?invitationId=42');
    assert.equal(google.readGoogleReturn(browser).attempt, undefined);
    const finish = google.googleCompletion(attempt);
    await Promise.all([finish(), finish()]);
    assert.equal(calls, 1);
    assert.equal(store.current().session.userId, 1);
});

test('automatic Google completion waits for the restoring tab to release its own lock', async () => {
    let locked = false;
    navigator.locks.request = async (_, ...args) => {
        if (locked) return args.at(-1)(null);
        locked = true;
        try { return await args.at(-1)({}); }
        finally { locked = false; }
    };
    let pending;
    const unsubscribe = store.subscribe(() => {
        if (store.current().phase !== 'ready') return;
        unsubscribe();
        pending = google.googleCompletion(googleAttempt())();
    });
    fetch.mock.mockImplementation(async path => {
        if (path.endsWith('/session')) return expired();
        if (path.endsWith('/session-issuance')) return reply({ issuanceToken: 'test' });
        return reply(user);
    });
    await auth.restore();
    await pending;
    assert.equal(store.current().session.userId, 1);
});

test('Google cancels stale or busy attempts before posting and preserves the active account', async t => {
    const browser = googleBrowser(t);
    fetch.mock.mockImplementation(async () => reply({ attemptId, authorizationUrl }));
    await google.startGoogle(false);
    const revision = localStorage.getItem(auth.REVISION);
    localStorage.setItem(auth.REVISION, 'b'.repeat(22));
    browser.location.search = '?google=complete';
    assert.equal(google.readGoogleReturn(browser).attempt, undefined);
    localStorage.setItem(auth.REVISION, revision);
    store.publish(user);
    const calls = fetch.mock.callCount();
    await assert.rejects(google.googleCompletion(googleAttempt())(), { code: 'CHANGED' });
    navigator.locks.request = (_, options, action) => action(null);
    await assert.rejects(google.startGoogle(true), { code: 'BUSY' });
    assert.equal(fetch.mock.callCount(), calls);
    assert.equal(store.current().session, user);
});

test('Google rate limit allows explicit retry and mail acceptance keeps the original revision', async () => {
    const revision = localStorage.getItem(auth.REVISION);
    const finish = google.googleCompletion(googleAttempt());
    let calls = 0;
    fetch.mock.mockImplementation(async path => {
        if (path.endsWith('/session-issuance')) return reply({ issuanceToken: 'test' });
        if (++calls === 1) return Response.json({ success: false, errorCode: 'AUTH_RATE_LIMITED' },
            { status: 429, headers: { 'Retry-After': '45' } });
        return Response.json({ success: true, data: { emailVerificationRequired: true } }, { status: 202 });
    });
    await assert.rejects(finish(), { retryAfter: 45 });
    assert.equal(await finish(), 'mail');
    assert.equal(store.current().session, null);
    assert.equal(localStorage.getItem(auth.REVISION), revision);
    assert.equal(localStorage.getItem('yms-auth-pending'), null);
});

test('Google retry survives a reload without automatically completing or crossing sessions', async t => {
    const browser = googleBrowser(t, '?invitationId=42');
    const revision = localStorage.getItem(auth.REVISION);
    const attempt = { attemptId, revision, invitation: '42', expiresAt: Date.now() + 600000 };
    browser.location.pathname = '/workspaces';
    let calls = 0;
    fetch.mock.mockImplementation(async (path, options) => {
        if (path.endsWith('/session-issuance')) return reply({ issuanceToken: 'test' });
        assert.deepEqual(JSON.parse(options.body), { attemptId, invitationId: 42 });
        if (++calls === 1) return Response.json({ success: false, errorCode: 'AUTH_RATE_LIMITED' },
            { status: 429, headers: { 'Retry-After': '1' } });
        return reply({ emailVerificationRequired: true });
    });
    const limited = google.googleCompletion(attempt);
    await assert.rejects(limited(), { retryAfter: 1 });
    const retry = google.readGoogleReturn(browser);
    assert.equal(retry.status, 'retry');
    assert.equal(calls, 1);
    const saved = new Map(sessionStorage.items);
    await google.googleCompletion(retry.attempt)();
    assert.equal(calls, 2);
    assert.equal(google.readGoogleReturn(browser), undefined);
    for (const [key, value] of saved) sessionStorage.setItem(key, value);
    localStorage.setItem(auth.REVISION, 'c'.repeat(22));
    assert.equal(google.readGoogleReturn(browser), undefined);
    localStorage.setItem(auth.REVISION, revision);
    assert.equal(google.readGoogleReturn(browser), undefined);
    for (const [key, value] of saved) sessionStorage.setItem(key, value);
    t.mock.method(Date, 'now', () => attempt.expiresAt);
    assert.equal(google.readGoogleReturn(browser), undefined);
    await assert.rejects(limited(), { code: 'INVALID_GOOGLE_RESULT' });
    assert.equal(calls, 2);
});

test('link refreshes an expired access token once under the original lock without nested locks', async t => {
    const browser = googleBrowser(t);
    store.publish(user);
    let locks = 0;
    navigator.locks.request = (_, options, action) => {
        assert.equal(++locks, 1);
        return action({});
    };
    const calls = [];
    fetch.mock.mockImplementation(async (path, options) => {
        calls.push(path);
        if (path.endsWith('/session')) {
            assert.equal(options.headers['X-YMS-Session-Context'], user.sessionContext);
            return reply({ ...user, accessToken: 'fresh' });
        }
        if (options.headers.Authorization === 'Bearer old') return expired();
        assert.equal(options.headers.Authorization, 'Bearer fresh');
        return reply({ authorizationUrl });
    });
    await google.startGoogle(true);
    assert.deepEqual(calls, ['/api/auth/google/link', '/api/auth/session', '/api/auth/google/link']);
    assert.equal(browser.location.assign.mock.callCount(), 1);
});

test('link never retries with another account and stops after a second 401', async t => {
    const browser = googleBrowser(t);
    store.publish(user);
    let links = 0;
    let replace = false;
    fetch.mock.mockImplementation(async path => {
        if (path.endsWith('/session')) return reply({ ...user, userId: replace ? 2 : 1, accessToken: 'fresh' });
        links++;
        return expired();
    });
    await assert.rejects(google.startGoogle(true));
    assert.equal(links, 2);
    replace = true;
    store.publish(user);
    await assert.rejects(google.startGoogle(true));
    await auth.restore();
    assert.equal(links, 3);
    assert.equal(browser.location.assign.mock.callCount(), 0);
});

test('Google confirmation strips the fragment and waits for explicit consent before posting', async t => {
    const { createConfirmationLinks, signupDestination } = await vite.ssrLoadModule('/src/auth/signup.ts');
    const browser = new EventTarget();
    const token = 'a'.repeat(43);
    browser.location = { pathname: '/signup/google/confirm', search: '?invitationId=42', hash: '#token=' + token };
    browser.history = { replaceState: t.mock.fn() };
    const calls = fetch.mock.callCount();
    const links = createConfirmationLinks(browser);
    assert.equal(browser.history.replaceState.mock.calls[0].arguments[2], '/signup/google/confirm?invitationId=42');
    assert.equal(fetch.mock.callCount(), calls);
    fetch.mock.mockImplementation(async (path, options) => {
        if (path.endsWith('/session-issuance')) return reply({ issuanceToken: 'test' });
        assert.equal(path, '/api/auth/google/confirm-email');
        assert.equal(options.headers['X-YMS-Auth-Revision'], localStorage.getItem(auth.REVISION));
        assert.deepEqual(JSON.parse(options.body), { token });
        return reply(user);
    });
    await auth.changeSession('google/confirm-email', { token: links.snapshot().token });
    assert.equal(store.current().session.userId, 1);
    const clean = new URL(browser.history.replaceState.mock.calls[0].arguments[2], 'https://example.test');
    assert.equal(signupDestination(clean.search), '/workspaces?invitationId=42');
    assert.equal(signupDestination(''), '/');
    links.dispose();
});

test('Google profile link uses the signed-in session and refuses a non-Google redirect', async t => {
    const browser = googleBrowser(t);
    store.publish(user);
    fetch.mock.mockImplementation(async (path, options) => {
        assert.equal(path, '/api/auth/google/link');
        assert.equal(options.headers.Authorization, 'Bearer old');
        return reply({ authorizationUrl: 'https://example.test/' });
    });
    await assert.rejects(google.startGoogle(true));
    assert.equal(browser.location.assign.mock.callCount(), 0);
    assert.equal(store.current().session, user);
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

test('a signup link opened after closing the request tab restores the invitation without tab storage', async () => {
    const signup = await vite.ssrLoadModule('/src/auth/signup.ts');
    fetch.mock.mockImplementation(async (url, options) => {
        if (url.endsWith('/signup')) {
            assert.deepEqual(JSON.parse(options.body), { email: 'member@example.test', invitationId: 42 });
            return reply(null);
        }
        if (url.endsWith('/session-issuance')) return reply({ issuanceToken: 'attempt' });
        return reply(user);
    });
    await signup.requestSignup('member@example.test', '?invitationId=42&redirect=other');
    assert.equal(sessionStorage.items.size, 0);
    const confirmation = await vite.ssrLoadModule('/src/auth/signup.ts?mail');
    const browser = new EventTarget();
    browser.location = new URL('https://yms.example/signup/confirm?invitationId=42&redirect=other#token=' + 'a'.repeat(43));
    browser.history = { replaceState: (_, __, path) => { browser.location = new URL(path, browser.location); } };
    const links = confirmation.createConfirmationLinks(browser);
    const { token, signal } = links.snapshot();
    assert.equal(browser.location.href, 'https://yms.example/signup/confirm?invitationId=42');
    assert.equal(token, 'a'.repeat(43));
    const path = await confirmation.confirmSignup({ name: '회원', password: 'example', token }, signal, browser.location.search);
    assert.equal(path, '/workspaces?invitationId=42');
    assert.equal(sessionStorage.items.size, 0);
    links.dispose();
});

test('malformed, duplicate and unsafe invitation IDs are never sent or used as destinations', async () => {
    const signup = await vite.ssrLoadModule('/src/auth/signup.ts');
    fetch.mock.mockImplementation(async (_, options) => {
        assert.deepEqual(JSON.parse(options.body), { email: 'member@example.test' });
        return reply(null);
    });
    for (const query of ['?invitationId=42/other', '?invitationId=1&invitationId=2', '?invitationId=0',
        '?invitationId=9007199254740992', '?redirect=other']) {
        assert.equal(signup.invitationId(query), '');
        await signup.requestSignup('member@example.test', query);
    }
});

test('confirmation offers both choices without exposing a token or activating signup', async () => {
    const { createElement } = await import('react');
    const { renderToStaticMarkup } = await import('react-dom/server');
    const { SignupEntry } = await vite.ssrLoadModule('/src/components/auth/SignupForm.tsx');
    const token = 'a'.repeat(43);
    const render = email => renderToStaticMarkup(createElement(SignupEntry, {
        email, token, signal: new AbortController().signal, signOut: () => assert.fail('automatic logout')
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

test('a second confirmation fragment replaces the form, aborts the first link and leaves no token in history', async () => {
    const { createConfirmationLinks } = await vite.ssrLoadModule('/src/auth/signup.ts');
    const browser = new EventTarget();
    browser.location = { pathname: '/signup/confirm', hash: '#token=' + 'a'.repeat(43) };
    browser.history = { replaceState: (_, __, path) => {
        assert.equal(path, '/signup/confirm');
        browser.location.hash = '';
    } };
    const links = createConfirmationLinks(browser);
    const first = links.snapshot();
    assert.equal(first.token, 'a'.repeat(43));
    browser.location.hash = '#token=' + 'b'.repeat(43);
    browser.dispatchEvent(new Event('hashchange'));
    const second = links.snapshot();
    assert.notEqual(first.key, second.key);
    assert.ok(first.signal.aborted);
    assert.equal(second.token, 'b'.repeat(43));
    assert.equal(browser.location.hash, '');
    browser.location.hash = '#token=invalid';
    browser.dispatchEvent(new Event('hashchange'));
    assert.equal(links.snapshot().token, '');
    assert.ok(second.signal.aborted);
    links.dispose();
});

test('switching confirmation links during issuance prevents submission of the superseded token', async () => {
    const signup = await vite.ssrLoadModule('/src/auth/signup.ts');
    const abort = new AbortController();
    fetch.mock.mockImplementation(async url => {
        if (url.endsWith('/session-issuance')) {
            abort.abort();
            return reply({ issuanceToken: 'attempt' });
        }
        if (url.endsWith('/resolve')) return new Response(null, { status: 204 });
        return expired();
    });
    await assert.rejects(signup.confirmSignup({ token: 'a'.repeat(43) }, abort.signal), { name: 'AbortError' });
    await auth.restore();
    assert.ok(!fetch.mock.calls.some(c => c.arguments[0].endsWith('/signup/confirm')));
});

test('a normal confirmation never uses a previous invitation stored in the tab', async () => {
    const signup = await vite.ssrLoadModule('/src/auth/signup.ts');
    sessionStorage.setItem('yms-signup-invitation', JSON.stringify({
        id: '42', revision: localStorage.getItem(auth.REVISION), expires: Date.now() + 60000
    }));
    fetch.mock.mockImplementation(async url => url.endsWith('/session-issuance')
        ? reply({ issuanceToken: 'attempt' }) : reply(user));
    assert.equal(await signup.confirmSignup({ token: 'b'.repeat(43) }), '/');
});

test('resending after expiry asks the server to revalidate the invitation from the mail link', async () => {
    const signup = await vite.ssrLoadModule('/src/auth/signup.ts');
    const query = '?invitationId=42';
    let attempts = 0;
    fetch.mock.mockImplementation(async (url, options) => {
        if (url.endsWith('/signup')) {
            assert.deepEqual(JSON.parse(options.body), { email: 'a@example.test', invitationId: 42 });
            return reply(null);
        }
        if (url.endsWith('/session-issuance')) return reply({ issuanceToken: 'attempt-' + ++attempts });
        if (JSON.parse(options.body).token === 'a'.repeat(43)) {
            return Response.json({ success: false, errorCode: 'INVALID_SIGNUP_TOKEN' }, { status: 400 });
        }
        return reply(user);
    });
    await assert.rejects(signup.confirmSignup({ token: 'a'.repeat(43) }, undefined, query), { code: 'INVALID_SIGNUP_TOKEN' });
    await signup.requestSignup('a@example.test', query);
    const path = await signup.confirmSignup({ token: 'b'.repeat(43) }, undefined, query);
    assert.equal(path, '/workspaces?invitationId=42');
    assert.equal(sessionStorage.items.size, 0);
});

for (const restored of [null, user]) {
    test('replacing an in-flight signup link ' + (restored ? 'stops on login' : 'uses the replacement invitation'), async () => {
        const signup = await vite.ssrLoadModule('/src/auth/signup.ts');
        const controller = new AbortController();
        const initial = localStorage.getItem(auth.REVISION);
        let attempts = 0;
        fetch.mock.mockImplementation(async (url, options) => {
            if (url.endsWith('/signup')) return reply(null);
            if (url.endsWith('/session-issuance')) return reply({ issuanceToken: 'attempt-' + ++attempts });
            if (url.endsWith('/resolve')) {
                assert.equal(options.headers['X-YMS-Session-Issuance'], 'attempt-1');
                return new Response(null, { status: 204 });
            }
            if (url.endsWith('/session')) return restored ? reply(restored) : expired();
            if (attempts === 1) {
                controller.abort();
                options.signal.throwIfAborted();
            }
            assert.equal(JSON.parse(options.body).token, 'b'.repeat(43));
            return reply(user);
        });
        await assert.rejects(signup.confirmSignup({ token: 'a'.repeat(43) }, controller.signal, '?invitationId=41'),
            { name: 'AbortError' });
        await auth.restore();
        assert.notEqual(localStorage.getItem(auth.REVISION), initial);
        assert.equal(localStorage.getItem('yms-auth-pending'), null);
        assert.deepEqual(store.current().session, restored);
        const replacement = signup.confirmSignup({ token: 'b'.repeat(43) }, undefined, '?invitationId=42');
        if (restored) await assert.rejects(replacement, { code: 'SIGNED_IN' });
        else assert.equal(await replacement, '/workspaces?invitationId=42');
        assert.equal(sessionStorage.items.size, 0);
    });
}

for (const [scenario, expiresAt, id] of [
    ['no expiration', null, 42],
    ['client clock two minutes ahead', '2026-12-18T00:01:00Z', 42],
    ['another invitation only', '2026-12-19T00:00:00Z', 43]
]) {
    test('mail invitation uses the server pending list and exact ID: ' + scenario, async t => {
        const { getMailInvitation } = await vite.ssrLoadModule('/src/api/workspaces/mailInvitation.ts');
        store.publish(user);
        t.mock.method(Date, 'now', () => Date.parse('2026-12-18T00:02:00Z'));
        const invitation = { invitationId: id, status: 'PENDING', expiresAt };
        const previous = apiClient.defaults.adapter;
        t.after(() => { apiClient.defaults.adapter = previous; });
        apiClient.defaults.adapter = async config => {
            assert.equal(config.method, 'get');
            assert.equal(config.url, '/workspace-invitations');
            assert.deepEqual(config.params, { status: 'PENDING' });
            return { config, data: { success: true, data: [invitation] } };
        };
        assert.deepEqual(await getMailInvitation('42'), id === 42 ? invitation : undefined);
    });
}

test('onboarding changes refresh waiting tabs from the server only for the matching revision', async () => {
    const pending = { ...user, policyConsentRequired: true, profileSetupRequired: true };
    fetch.mock.mockImplementation(async () => reply(pending));
    await auth.restore();
    const revision = localStorage.getItem(auth.REVISION);
    const count = fetch.mock.calls.length;
    await auth.syncOnboarding('old:policy');
    assert.equal(fetch.mock.calls.length, count);
    auth.announceOnboarding(pending, 'policy');
    const signal = localStorage.getItem(auth.ONBOARDING);
    assert.equal(signal, revision + ':policy');
    fetch.mock.mockImplementation(async () => reply({ ...pending, policyConsentRequired: false }));
    await auth.syncOnboarding(signal);
    assert.equal(store.current().session.policyConsentRequired, false);
    auth.announceOnboarding(pending, 'profile');
    fetch.mock.mockImplementation(async () => reply({ ...user, profileSetupRequired: false, policyConsentRequired: false }));
    await auth.syncOnboarding(localStorage.getItem(auth.ONBOARDING));
    assert.equal(store.current().session.profileSetupRequired, false);
    await auth.syncOnboarding(signal);
    assert.equal(fetch.mock.calls.length, count + 2);
    assert.equal(localStorage.getItem(auth.REVISION), revision);
});

test('a delayed success from a superseded link is resolved against the cookie before publication', async () => {
    const signup = await vite.ssrLoadModule('/src/auth/signup.ts');
    const controller = new AbortController();
    const seen = [];
    const sessions = [];
    const unsubscribe = store.subscribe(() => {
        if (store.current().session) sessions.push(store.current().session);
    });
    try {
        fetch.mock.mockImplementation(async (url, options) => {
            seen.push(url.split('/').at(-1));
            if (url.endsWith('/session-issuance')) return reply({ issuanceToken: 'old-attempt' });
            if (url.endsWith('/signup/confirm')) {
                controller.abort();
                assert.ok(options.signal.aborted);
                return reply(user);
            }
            if (url.endsWith('/resolve')) {
                assert.equal(options.headers['X-YMS-Session-Issuance'], 'old-attempt');
                return new Response(null, { status: 204 });
            }
            return expired();
        });
        await assert.rejects(signup.confirmSignup({ token: 'a'.repeat(43) }, controller.signal), { name: 'AbortError' });
        await auth.restore();
        assert.deepEqual(seen.slice(0, 4), ['session-issuance', 'confirm', 'resolve', 'session']);
        assert.deepEqual(sessions, []);
        assert.equal(store.current().phase, 'ready');
        assert.equal(localStorage.getItem('yms-auth-pending'), null);
    } finally {
        unsubscribe();
    }
});

test('a profile completion signal arriving during consent restoration is not lost', async () => {
    const waiting = { ...user, policyConsentRequired: true, profileSetupRequired: true };
    fetch.mock.mockImplementation(async () => reply(waiting));
    await auth.restore();
    const revision = localStorage.getItem(auth.REVISION);
    fetch.mock.mockImplementationOnce(async () => reply({ ...waiting, policyConsentRequired: false }));
    fetch.mock.mockImplementation(async () => reply({ ...user, policyConsentRequired: false, profileSetupRequired: false }));
    await Promise.all([auth.syncOnboarding(revision + ':policy'), auth.syncOnboarding(revision + ':profile')]);
    assert.equal(store.current().session.profileSetupRequired, false);
    assert.equal(store.current().session.policyConsentRequired, false);
});
