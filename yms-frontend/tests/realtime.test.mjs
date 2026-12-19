import assert from 'node:assert/strict';
import { after, test } from 'node:test';
import { setImmediate as tick } from 'node:timers/promises';
import { createServer } from 'vite';

const vite = await createServer({ configFile: false, server: { middlewareMode: true, ws: false }, appType: 'custom' });
after(() => vite.close());
const { RealtimeConnection } = await vite.ssrLoadModule('/src/realtime/connection.ts');
const { createChatAdapter } = await vite.ssrLoadModule('/src/api/chat/realtimeChat.ts');
const { ChatSession } = await vite.ssrLoadModule('/src/chat/chatSession.ts');
const { NotificationFeed, markRead } = await vite.ssrLoadModule('/src/api/rest/notifications.ts');
const { apiClient } = await vite.ssrLoadModule('/src/api/client.ts');
const { publish, current } = await vite.ssrLoadModule('/src/auth/authStorage.ts');
const { resolveNotificationDestination } = await vite.ssrLoadModule('/src/api/notifications/notificationTargets.ts');

const owner = { sessionContext: 'test', userId: 3, accessToken: 'test-only',
    accessTokenExpiresAt: new Date(Date.now() + 360000).toISOString() };
const scope = { userId: 3, workspaceId: 7 };
const room = { projectId: 2, archived: false, lastMessageId: null, lastReadMessageId: null, unreadCount: 0 };
const message = { projectId: 2, senderUserId: 3, chatMessageId: 8, previousMessageId: null,
    clientMessageId: crypto.randomUUID(), message: 'hello' };

/** 실제 stompjs 프레임을 받아 구독 등록 순서와 수신 탭을 제어한다. */
class BrokerSocket {
    static instances = [];
    static OPEN = 1;
    frames = [];
    readyState = 1;
    constructor(url) {
        assert.equal(url, 'wss://app.test/ws');
        BrokerSocket.instances.push(this);
        queueMicrotask(() => this.onopen?.({}));
    }
    send(frame) { this.frames.push(frame); }
    close() {
        this.readyState = 3;
        this.onclose?.({});
    }
    connect() {
        this.onmessage({ data: 'CONNECTED\nversion:1.2\nheart-beat:0,0\n\n\0' });
    }
    subscriptions() {
        return this.frames.filter(f => f.startsWith('SUBSCRIBE\n')).map(frame =>
            Object.fromEntries(frame.split('\n').slice(1).filter(line => line.includes(':')).map(line => line.split(':'))));
    }
    deliver(subscription, body) {
        this.onmessage({ data: 'MESSAGE\nsubscription:' + subscription.id + '\ndestination:' +
            subscription.destination + '\nmessage-id:1\n\n' + JSON.stringify(body) + '\0' });
    }
    status(subscription, status = 'READY') {
        this.deliver(this.subscriptions()[0], { subscriptionId: subscription.id, destination: subscription.destination, status });
    }
}

/** 운영 인증·외부 네트워크 없이 동일 출처 연결과 REST 요청을 관찰한다. */
function fixture(t, respond) {
    for (const [name, value] of Object.entries({ localStorage: { getItem: () => '' },
        location: { protocol: 'https:', host: 'app.test' }, WebSocket: BrokerSocket })) {
        const previous = Object.getOwnPropertyDescriptor(globalThis, name);
        Object.defineProperty(globalThis, name, { configurable: true, value });
        t.after(() => {
            if (previous) Object.defineProperty(globalThis, name, previous);
            else delete globalThis[name];
        });
    }
    const original = apiClient.defaults.adapter;
    const calls = [];
    apiClient.defaults.adapter = async config => {
        calls.push(config);
        return { status: 200, config, data: { success: true, data: await respond(config) } };
    };
    publish(owner);
    BrokerSocket.instances = [];
    const socket = new RealtimeConnection(owner.sessionContext);
    t.after(() => {
        socket.stop();
        publish(null);
        apiClient.defaults.adapter = original;
    });
    return { socket, calls };
}

test('토큰 갱신 중 오프라인·503을 만나도 같은 세션으로 지수 재시도한 뒤 새 토큰만 사용한다', async t => {
    t.mock.timers.enable({ apis: ['setTimeout'] });
    const { socket } = fixture(t);
    t.mock.method(navigator.locks, 'request', async (_, run) => run());
    let attempts = 0;
    t.mock.method(globalThis, 'fetch', async () => {
        if (++attempts === 1) throw new TypeError('offline');
        if (attempts === 2) return new Response(null, { status: 503 });
        return Response.json({ success: true, data: { ...owner, accessToken: 'renewed' } });
    });
    const expired = { ...owner, accessTokenExpiresAt: new Date(0).toISOString() };
    publish(expired);
    socket.start();
    await tick();
    for (const delay of [1000, 2000]) {
        assert.equal(current().session, expired);
        assert.equal(BrokerSocket.instances.length, 0);
        t.mock.timers.tick(delay);
        await tick();
    }
    assert.equal(attempts, 3);
    assert.match(BrokerSocket.instances[0].frames[0], /Authorization:Bearer renewed/);
});

test('동일 세션 토큰 갱신과 방 재진입은 초안을 보존하고 다른 방과 세션에는 노출하지 않는다', async t => {
    const { socket } = fixture(t, () => room);
    const chat = new ChatSession(scope, createChatAdapter(scope, socket));
    chat.start();
    const close = chat.openRoom(2);
    await tick();
    chat.setDraft(2, '작성 중');
    publish({ ...owner, accessToken: 'renewed' });
    close();
    chat.openRoom(2, true);
    await tick();
    assert.equal(chat.getRoom(2).draft, '작성 중');
    assert.equal(chat.getRoom(3).draft, '');
    chat.stop();
    assert.equal(chat.getRoom(2).draft, '');
});

test('한 연결에서 제어 READY, 제작팀·결과 READY, 방 READY 순으로 복구하고 확정 메시지는 한 번만 반영한다', async t => {
    const { socket, calls } = fixture(t, ({ url }) => url.endsWith('/messages')
        ? { messages: [], nextBeforeMessageId: null } : room);
    const chat = new ChatSession(scope, createChatAdapter(scope, socket));
    chat.start();
    const close = chat.openRoom(2);
    const events = [];
    const unsubscribe = socket.subscribe({ destination: '/user/queue/notifications', message: event => events.push(event) });
    socket.start();
    socket.start();
    await tick();
    assert.equal(BrokerSocket.instances.length, 1);
    const ws = BrokerSocket.instances[0];
    assert.match(ws.frames[0], /Authorization:Bearer test-only/);
    assert.match(ws.frames[0], /heart-beat:10000,10000/);
    ws.connect();
    const [control] = ws.subscriptions();
    assert.equal(ws.subscriptions().length, 1);
    assert.equal(control.destination, '/user/queue/subscription-status');
    ws.status(control);
    const [, summary, result, notices] = ws.subscriptions();
    assert.equal(summary.workspaceId, '7');
    assert.equal(summary.ack, 'auto');
    assert.equal(new Set(ws.subscriptions().map(item => item.id)).size, 4);
    ws.status(summary);
    ws.status(notices);
    ws.deliver(notices, { notificationId: 1 });
    assert.equal(events.length, 1);
    assert.equal(ws.subscriptions().length, 4);
    ws.status(result);
    await tick();
    const topic = ws.subscriptions().at(-1);
    assert.equal(topic.destination, '/topic/projects/2');
    assert.equal(calls.some(c => c.url.endsWith('/messages')), false);
    await chat.send(2, 'blocked');
    assert.equal(ws.frames.some(frame => frame.startsWith('SEND\n')), false);
    ws.status(topic);
    await tick();
    assert.equal(calls.at(-1).url, '/projects/2/messages');
    chat.setDraft(2, 'hello');
    const sending = chat.send(2, 'hello', message.clientMessageId);
    assert.equal(chat.getRoom(2).draft, '');
    assert.match(ws.frames.at(-1), /destination:\/app\/projects\/2\/messages/);
    ws.deliver(topic, message);
    ws.deliver(result, { projectId: 2, clientMessageId: message.clientMessageId, success: true, data: message });
    await sending;
    assert.deepEqual(chat.getRoom(2).messages, [message]);
    assert.equal(chat.getRoom(2).pending.length, 0);
    close();
    unsubscribe();
    ws.deliver(notices, { notificationId: 2 });
    assert.equal(events.length, 1);
    chat.stop();
});

test('이전 연결을 폐기하고 재구독한 뒤 누락 이력을 복구하며 구독 거절 시 대화를 지운다', async t => {
    const { socket } = fixture(t, ({ url }) => url.endsWith('/messages')
        ? { messages: BrokerSocket.instances.length === 1 ? [] : [message], nextBeforeMessageId: null } : room);
    const chat = new ChatSession(scope, createChatAdapter(scope, socket));
    chat.start();
    chat.openRoom(2);
    socket.start();
    for (let i = 0; i < 3; ++i) {
        await tick();
        const ws = BrokerSocket.instances[i];
        ws.connect();
        ws.status(ws.subscriptions()[0]);
        ws.status(ws.subscriptions()[1]);
        ws.status(ws.subscriptions()[2]);
        await tick();
        const topic = ws.subscriptions().at(-1);
        ws.status(topic, i === 2 ? 'REJECTED' : 'READY');
        await tick();
        if (i === 0) {
            const sent = chat.send(2, 'hello', message.clientMessageId);
            chat.setDraft(2, 'next');
            ws.close();
            await sent;
            assert.ok(chat.getRoom(2).pending[0].error);
            assert.equal(chat.getRoom(2).connection, 'disconnected');
        } else if (i === 1) {
            assert.equal(chat.getRoom(2).draft, 'next');
            assert.deepEqual(chat.getRoom(2).messages, [message]);
            assert.equal(chat.getRoom(2).pending.length, 0);
        } else {
            assert.equal(chat.getRoom(2).access, 'denied');
            assert.equal(chat.getRoom(2).draft, '');
            assert.deepEqual(chat.getRoom(2).messages, []);
        }
        if (i < 2) socket.reconnect();
    }
    chat.stop();
});

test('알림 커서 재시도, 중복 ID 제거, 지연 응답 폐기 및 서버 미확인 수를 보존한다', async () => {
    const cursor = { timestamp: '2026-01-01T00:00:00Z', notificationId: 10 };
    const first = { notifications: [{ notificationId: 10 }], unreadCount: 200, nextCursor: cursor };
    const stale = Promise.withResolvers();
    let call = 0;
    const feed = new NotificationFeed({ unreadOnly: true }, async query => {
        if (++call === 1) return stale.promise;
        if (call === 2) return first;
        assert.equal(query.beforeTimestamp, cursor.timestamp);
        assert.equal(query.beforeNotificationId, cursor.notificationId);
        if (call === 3) throw new Error();
        return { ...first, notifications: [{ notificationId: 10 }, { notificationId: 9 }], nextCursor: null };
    });
    const waiting = feed.refresh();
    await feed.refresh();
    await feed.more();
    assert.ok(feed.snapshot().loadErrorMessage);
    assert.deepEqual(feed.snapshot().notifications, first.notifications);
    await feed.more();
    stale.resolve(first);
    await waiting;
    assert.equal(feed.snapshot().unreadCount, 200);
    assert.deepEqual(feed.snapshot().notifications.map(row => row.notificationId), [10, 9]);
});

test('알림 대상은 실제 팀·방과 본인 초대를 조회하고 읽음 요청에 수신자 ID를 넣지 않는다', async t => {
    const { calls } = fixture(t, ({ url }) => {
        if (url === '/workspaces') return [{ workspaceId: 7, myRole: 'MEMBER' }];
        if (url === '/workspace-invitations') return [{ invitationId: 9, workspaceId: 8, status: 'PENDING',
            expiresAt: new Date(Date.now() + 60000).toISOString() }];
        return room;
    });
    const notice = { notificationType: 'NEW_CHAT', workspaceId: 7, projectId: 2, taskId: null,
        settlementId: null, workspaceInvitationId: null };
    assert.equal((await resolveNotificationDestination(notice, owner)).path, '/messenger?projectId=2');
    assert.equal(calls.at(-1).url, '/workspaces/7/chat-rooms/2');
    assert.equal((await resolveNotificationDestination({ ...notice, workspaceId: 8 }, owner)).kind, 'blocked');
    const invite = { ...notice, workspaceId: 8, projectId: null, notificationType: 'WORKSPACE_INVITATION', workspaceInvitationId: 9 };
    assert.deepEqual(await resolveNotificationDestination(invite, owner), {
        kind: 'ready', path: '/workspaces?invitationId=9', workspaceId: null
    });
    assert.deepEqual(calls.at(-1).params, { status: 'ALL' });
    await markRead(9);
    assert.equal(calls.at(-1).url, '/notifications/9/read');
    await markRead(undefined, 7);
    assert.equal(calls.at(-1).method, 'patch');
    assert.deepEqual(calls.at(-1).params, { workspaceId: 7 });
});

test('제어 응답 10초 초과 시 재접속하고 지연 프레임과 로그아웃 후 재시도를 버린다', async t => {
    t.mock.timers.enable({ apis: ['setTimeout'] });
    const { socket } = fixture(t, () => ({}));
    socket.start();
    await tick();
    const old = BrokerSocket.instances[0];
    old.connect();
    t.mock.timers.tick(10000);
    await tick();
    t.mock.timers.tick(999);
    await tick();
    assert.equal(BrokerSocket.instances.length, 1);
    t.mock.timers.tick(1);
    await tick();
    assert.equal(BrokerSocket.instances.length, 2);
    const next = BrokerSocket.instances[1];
    next.connect();
    const events = [];
    const stop = socket.subscribe({ destination: '/user/queue/notifications', message: value => events.push(value) });
    next.status(next.subscriptions()[0]);
    const notification = next.subscriptions()[1];
    next.status(notification);
    publish(null);
    next.deliver(notification, { notificationId: 1 });
    assert.equal(events.length, 0);
    next.close();
    t.mock.timers.tick(31000);
    await tick();
    assert.equal(BrokerSocket.instances.length, 2);
    stop();
});

test('전송 결과가 사라지면 동일 UUID와 본문만 재전송하고 다른 방 응답은 제외한다', async t => {
    t.mock.timers.enable({ apis: ['setTimeout'] });
    const { socket } = fixture(t, ({ url }) => url.endsWith('/messages')
        ? { messages: [], nextBeforeMessageId: null } : room);
    const chat = new ChatSession(scope, createChatAdapter(scope, socket));
    chat.start();
    chat.openRoom(2);
    socket.start();
    await tick();
    const ws = BrokerSocket.instances[0];
    ws.connect();
    for (let i = 0; i < 4; i++) {
        ws.status(ws.subscriptions()[i]);
        await tick();
    }
    const result = ws.subscriptions()[2];
    const pending = chat.send(2, message.message, message.clientMessageId);
    ws.deliver(result, { projectId: 5, clientMessageId: message.clientMessageId, success: true, data: message });
    t.mock.timers.tick(10000);
    await pending;
    assert.ok(chat.getRoom(2).pending[0].error);
    await chat.send(2, 'changed', message.clientMessageId);
    const retry = chat.send(2, message.message, message.clientMessageId);
    const frames = ws.frames.filter(frame => frame.startsWith('SEND\n'));
    assert.equal(frames.length, 2);
    assert.equal(frames[0], frames[1]);
    ws.deliver(result, { projectId: 2, clientMessageId: message.clientMessageId, success: true, data: message });
    await retry;
    assert.deepEqual(chat.getRoom(2).messages, [message]);
    chat.stop();
});

test('권한 회수 신호는 방 식별자 없이 헤더와 제작팀 미확인 목록을 함께 갱신한다', async () => {
    const chat = { notificationId: 5, workspaceId: 7, notificationType: 'NEW_CHAT' };
    const task = { notificationId: 4, workspaceId: 7, notificationType: 'TASK_UPDATE' };
    let removed = false;
    const fetchPage = async query => ({
        notifications: (removed ? [task] : [chat, task]).slice(0, query.limit),
        unreadCount: removed ? 1 : 2, nextCursor: null
    });
    const badge = new NotificationFeed({ limit: 1 }, fetchPage);
    const dashboard = new NotificationFeed({ workspaceId: 7, unreadOnly: true, limit: 5 }, fetchPage);
    await Promise.all([badge.refresh(), dashboard.refresh()]);
    assert.equal(badge.snapshot().unreadCount, 2);
    assert.deepEqual(dashboard.snapshot().notifications, [chat, task]);
    removed = true;
    for (const feed of [badge, dashboard]) feed.receive({ success: true, type: 'CHAT_ACCESS_LOST' });
    await tick();
    assert.equal(badge.snapshot().unreadCount, 1);
    assert.deepEqual(dashboard.snapshot().notifications, [task]);
});

test('더 보기 중 여러 탭에서 읽음이 도착하면 요청을 마치고 펼친 끝까지 한 번만 재조회한다', async () => {
    const timestamp = '2026-01-01T00:00:00Z';
    const rows = [4, 3, 2, 1].map(notificationId => ({ notificationId, timestamp, read: false }));
    const more = Promise.withResolvers();
    const calls = [];
    const feed = new NotificationFeed({ limit: 2 }, async ({ beforeNotificationId }) => {
        calls.push(beforeNotificationId);
        if (calls.length === 2) return more.promise;
        return {
            notifications: beforeNotificationId ? rows.slice(2) : rows.slice(0, 2),
            nextCursor: beforeNotificationId ? null : rows[1],
            unreadCount: rows.filter(row => !row.read).length
        };
    });
    await feed.refresh();
    const pending = feed.more();
    const stale = rows.slice(2);
    rows[2] = { ...rows[2], read: true };
    feed.receive({ success: true, type: 'CHAT_READ' });
    feed.receive({ success: true, type: 'CHAT_READ' });
    assert.deepEqual(calls, [undefined, 3]);
    more.resolve({ notifications: stale, nextCursor: null, unreadCount: 4 });
    await pending;
    await tick();
    assert.deepEqual(calls, [undefined, 3, undefined, 3]);
    assert.deepEqual(feed.snapshot().notifications, rows);
    assert.equal(feed.snapshot().unreadCount, 3);
    assert.equal(feed.snapshot().nextCursor, null);
});

test('더 보기 실패 직후 자동 동기화가 성공해도 실패한 페이지를 다시 시도할 수 있다', async () => {
    const cursor = { notificationId: 2, timestamp: '2026-01-01T00:00:00Z' };
    const more = Promise.withResolvers();
    let attempts = 0;
    const feed = new NotificationFeed({}, async query => {
        if (!query.beforeNotificationId) return { notifications: [cursor], nextCursor: cursor, unreadCount: 0 };
        if (++attempts === 1) return more.promise;
        return { notifications: [{ notificationId: 1 }], nextCursor: null, unreadCount: 0 };
    });
    await feed.refresh();
    const pending = feed.more();
    feed.receive({ type: 'CHAT_READ', success: true });
    more.reject(new Error('offline'));
    await pending;
    await tick();
    assert.ok(feed.snapshot().loadErrorMessage);
    await feed.retry();
    assert.deepEqual(feed.snapshot().notifications.map(row => row.notificationId), [2, 1]);
    assert.equal(feed.snapshot().loadErrorMessage, null);
});

test('필터가 폐기되면 진행 중인 조회와 대기 중인 권한 회수 재조회도 폐기한다', async () => {
    const page = Promise.withResolvers();
    let calls = 0;
    const feed = new NotificationFeed({}, () => { calls++; return page.promise; });
    const pending = feed.refresh();
    feed.receive({ success: true, type: 'CHAT_ACCESS_LOST' });
    feed.cancel();
    page.resolve({ notifications: [{ notificationId: 7 }], nextCursor: null, unreadCount: 1 });
    await pending;
    assert.equal(calls, 1);
    assert.deepEqual(feed.snapshot().notifications, []);
});

test('새 알림 도착 시 펼친 범위와 더 보기 커서를 유지하고 중간 실패 시 목록을 보존한다', async () => {
    const timestamp = '2026-01-01T00:00:00Z';
    let ids = [5, 4, 3, 2, 1];
    let fail = false;
    const feed = new NotificationFeed({ limit: 2, unreadOnly: true }, async ({ beforeNotificationId: before }) => {
        if (fail && before) throw new Error('offline');
        const rows = ids.filter(id => !before || id < before);
        const notifications = rows.slice(0, 2).map(notificationId => ({ notificationId, timestamp }));
        return { notifications, unreadCount: ids.length, nextCursor: rows.length > 2 ? notifications[1] : null };
    });
    const shown = () => feed.snapshot().notifications.map(row => row.notificationId);
    await feed.refresh();
    await feed.more();
    ids.unshift(6);
    fail = true;
    feed.receive({ notificationId: 6 });
    await tick();
    assert.deepEqual(shown(), [5, 4, 3, 2]);
    assert.ok(feed.snapshot().loadErrorMessage);
    fail = false;
    await feed.retry();
    assert.deepEqual(shown(), [6, 5, 4, 3, 2]);
    assert.equal(feed.snapshot().nextCursor.notificationId, 2);
    await feed.more();
    assert.deepEqual(shown(), ids);
    ids = [7, 6, 4, 3];
    await feed.refresh();
    assert.deepEqual(shown(), ids);
    assert.equal(feed.snapshot().unreadCount, 4);
});

test('새 메시지는 같은 방의 이전 알림을 교체하고 읽은 뒤에는 미읽음 표시를 지운다', async () => {
    const { createElement } = await import('react');
    const { renderToStaticMarkup } = await import('react-dom/server');
    const { default: NotificationList } = await vite.ssrLoadModule('/src/components/common/NotificationList.tsx');
    const item = { notificationId: 1, notificationType: 'NEW_CHAT', projectId: 2, workspaceId: 7,
        messageSummary: '첫 메시지', read: false, chatUnreadCount: 1, timestamp: '2026-12-01T02:00:00Z' };
    const feed = new NotificationFeed({}, async () => ({
        notifications: [{ ...item }], unreadCount: item.read ? 0 : 1, nextCursor: null
    }));
    const render = () => renderToStaticMarkup(createElement(NotificationList, feed.snapshot()));
    await feed.refresh();
    Object.assign(item, { notificationId: 2, messageSummary: '최신 메시지', chatUnreadCount: 2 });
    feed.receive(item);
    await tick();
    assert.equal(feed.snapshot().unreadCount, 1);
    assert.match(render(), /미읽음 2건/);
    assert.match(render(), /최신 메시지/);
    assert.doesNotMatch(render(), /첫 메시지/);
    Object.assign(item, { read: true, chatUnreadCount: 0 });
    await feed.refresh();
    assert.equal(feed.snapshot().unreadCount, 0);
    assert.doesNotMatch(render(), /미읽음/);
});

test('복구 중 도착한 알림은 같은 ID끼리 합쳐 첫 페이지와 미확인 수를 다시 조회한다', async () => {
    const first = Promise.withResolvers();
    const item = { workspaceId: 7, notificationId: 19 };
    let calls = 0;
    const feed = new NotificationFeed({ workspaceId: 7 }, async () => ++calls === 1 ? first.promise
        : { notifications: [item], nextCursor: null, unreadCount: 12 });
    const load = feed.refresh();
    feed.receive(item);
    feed.receive(item);
    first.resolve({ notifications: [], unreadCount: 0, nextCursor: null });
    await load;
    await tick();
    feed.receive({ ...item, workspaceId: 8, notificationId: 20 });
    feed.receive(item);
    assert.equal(calls, 2);
    assert.deepEqual(feed.snapshot().notifications, [item]);
    assert.equal(feed.snapshot().unreadCount, 12);
});

test('제작팀 변경 후 이전 방의 늦은 메시지와 전송 응답이 새 제작팀으로 넘어가지 않는다', async t => {
    const { socket, calls } = fixture(t, ({ url }) => url.endsWith('/messages')
        ? { messages: [], nextBeforeMessageId: null } : room);
    const chat = new ChatSession(scope, createChatAdapter(scope, socket));
    chat.start();
    chat.openRoom(2);
    socket.start();
    await tick();
    const ws = BrokerSocket.instances[0];
    ws.connect();
    for (let i = 0; i < 4; i++) {
        ws.status(ws.subscriptions()[i]);
        await tick();
    }
    const [,oldSummary, oldResults, oldRoom] = ws.subscriptions();
    const sending = chat.send(2, message.message, message.clientMessageId);
    chat.stop();
    const nextScope = { userId: 3, workspaceId: 9 };
    const next = new ChatSession(nextScope, createChatAdapter(nextScope, socket));
    next.start();
    const size = calls.length;
    ws.deliver(oldSummary, { workspaceId: 7, projectId: 2, type: 'ROOM_REMOVED' });
    ws.deliver(oldRoom, message);
    ws.deliver(oldResults, { ...message, success: true, data: message });
    await sending;
    assert.equal(ws.subscriptions()[4].workspaceId, '9');
    assert.equal(BrokerSocket.instances.length, 1);
    assert.equal(calls.length, size);
    assert.deepEqual(chat.getRoom(2).messages, []);
    assert.deepEqual(next.getRoom(2).messages, []);
    next.stop();
});
