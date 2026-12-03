import assert from 'node:assert/strict';
import { after, test } from 'node:test';
import { setTimeout as delay } from 'node:timers/promises';
import { createServer } from 'vite';

const vite = await createServer({ configFile: false, server: { middlewareMode: true, ws: false }, appType: 'custom' });
after(() => vite.close());
const { ChatSession } = await vite.ssrLoadModule('/src/chat/chatSession.ts');
const {
    createMockChatAdapter, failNextMockChatRequest, setMockChatConnection
} = await vite.ssrLoadModule('/src/api/chat/mockChatAdapter.ts');
const { readProject, replaceProject } = await vite.ssrLoadModule('/src/api/projects/projectStore.ts');
const owner = { workspaceId: 1, userId: 24601 };
const editor = { workspaceId: 1, userId: 24604 };
const ownerApi = createMockChatAdapter(owner);
const editorApi = createMockChatAdapter(editor);

function data(result) {
    assert.equal(result.success, true, result.message);
    return result.data;
}

async function waitFor(ready) {
    for (let attempt = 0; attempt < 120; attempt += 1) {
        if (ready()) return;
        await delay(20);
    }
    assert.fail('Expected chat state was not reached');
}

function deferred() {
    let resolve;
    const promise = new Promise(fulfill => { resolve = fulfill; });
    return { promise, resolve };
}

const message = (id, previousMessageId, projectId = 11) => ({
    chatMessageId: id, previousMessageId, projectId, clientMessageId: crypto.randomUUID(), senderProjectMemberId: 1,
    senderUserId: editor.userId, senderName: 'Editor', message: String(id), sentAt: new Date().toISOString()
});

function controlledAdapter(snapshot, seed) {
    let roomListener;
    let messageListener;
    const response = value => ({ success: true, data: value });
    const state = { summary: snapshot, messages: seed, roomRequests: 0 };
    const adapter = {
        listRooms: async () => response({ items: [state.summary], page: 1, size: 20, totalCount: 1 }),
        getRoom: async () => {
            state.roomRequests += 1;
            return response(state.summary);
        },
        getMessages: async () => response({ messages: state.messages, hasMore: false, nextBeforeMessageId: null }),
        markRead: async () => response(state.summary),
        send: async () => assert.fail('Unexpected send'),
        subscribeRooms: listener => {
            roomListener = listener;
            return () => { roomListener = undefined; };
        },
        subscribeMessages: (_id, listener) => {
            messageListener = listener;
            return () => { messageListener = undefined; };
        },
        subscribeConnection: listener => { listener('connected'); return () => {}; },
        reconnect: () => {}
    };
    return { state, adapter, room: event => roomListener?.(event), message: item => messageListener?.(item) };
}

test('chat access is limited to active participants, with separate archive and read rules', async () => {
    assert.equal((await ownerApi.getRoom(12)).errorCode, 'FORBIDDEN_CHAT_ACCESS');
    assert.equal((await ownerApi.markRead(12, 5000)).errorCode, 'FORBIDDEN_CHAT_ACCESS');
    assert.ok(!data(await ownerApi.listRooms()).items.some(room => room.projectId === 12));
    assert.equal(data(await editorApi.getRoom(12)).archived, true);
    assert.equal((await editorApi.send(12, { clientMessageId: crypto.randomUUID(), message: 'Archive' })).errorCode, 'ARCHIVED_PROJECT_CHAT_SEND_FORBIDDEN');
    assert.equal(data(await editorApi.getMessages(12)).messages.length, 0);
    const view = data(await ownerApi.send(14, { clientMessageId: crypto.randomUUID(), message: 'VIEW can send' }));
    assert.equal(data(await ownerApi.getRoom(14)).unreadCount, 0);
    assert.equal(data(await ownerApi.markRead(14, view.chatMessageId)).lastReadMessageId, view.chatMessageId);
    assert.equal((await ownerApi.markRead(11, view.chatMessageId)).errorCode, 'INVALID_INPUT_VALUE');

    const newest = data(await editorApi.getMessages(11));
    const older = data(await editorApi.getMessages(11, { beforeMessageId: newest.nextBeforeMessageId }));
    assert.equal(newest.messages.length, 50);
    assert.equal(newest.nextBeforeMessageId, newest.messages[0].chatMessageId);
    assert.ok(older.messages.at(-1).chatMessageId < newest.messages[0].chatMessageId);
    assert.equal(older.nextBeforeMessageId, null);
});

test('new participation starts at the existing tail and rejoining preserves the read position', async () => {
    const project = readProject(1, 14);
    const entrant = { ...project.members[1], userId: 24602, workspaceMemberId: 102, active: true };
    const newcomer = createMockChatAdapter({ workspaceId: 1, userId: entrant.userId });
    const tail = data(await ownerApi.getRoom(14)).lastMessageId;
    replaceProject({ ...project, members: [...project.members, entrant] });
    assert.equal(data(await newcomer.getRoom(14)).lastReadMessageId, tail);
    assert.equal(data(await newcomer.getRoom(14)).unreadCount, 0);
    const eventTypes = [];
    const stop = newcomer.subscribeRooms(event => eventTypes.push(event.type));
    let deliveries = 0;
    const stopMessages = newcomer.subscribeMessages(14, () => { deliveries += 1; });
    try {
        const inFlight = newcomer.send(14, { clientMessageId: crypto.randomUUID(), message: 'In flight before exclusion' });
        replaceProject({ ...project, members: [...project.members, { ...entrant, active: false }] });
        assert.equal((await inFlight).errorCode, 'FORBIDDEN_CHAT_ACCESS');
        const denied = await newcomer.getMessages(14);
        assert.equal(denied.errorCode, 'FORBIDDEN_CHAT_ACCESS');
        assert.equal((await newcomer.send(14, { clientMessageId: crypto.randomUUID(), message: 'Denied' })).errorCode, 'FORBIDDEN_CHAT_ACCESS');
        assert.equal((await newcomer.markRead(14, tail)).errorCode, 'FORBIDDEN_CHAT_ACCESS');
        data(await ownerApi.send(14, { clientMessageId: crypto.randomUUID(), message: 'While away' }));
        assert.equal(deliveries, 0);
        replaceProject({ ...project, members: [...project.members, entrant] });
        const returned = data(await newcomer.getRoom(14));
        assert.equal(returned.lastReadMessageId, tail);
        assert.equal(returned.unreadCount, 1);
        assert.equal(data(await newcomer.getMessages(14)).messages.at(-1).message, 'While away');
        assert.deepEqual(eventTypes, ['ROOM_REMOVED', 'ROOM_STATE_CHANGED']);
    } finally {
        stopMessages();
        stop();
        replaceProject(project);
    }
});

test('closed rooms receive summaries independently of search and page', async () => {
    const session = new ChatSession(owner, ownerApi);
    const events = [];
    const stop = ownerApi.subscribeRooms(event => events.push(event));
    const stopList = session.subscribeRoomChanges(() => events.push('list changed'));
    session.start();
    try {
        const page = data(await session.listRooms({ keyword: '카메라', size: 1 }));
        assert.deepEqual(page.items.map(room => room.projectId), [11]);
        const before = data(await ownerApi.getRoom(14));
        const fromPeer = data(await editorApi.send(14, { clientMessageId: crypto.randomUUID(), message: 'Outside current search' }));
        const update = events.find(event => event.type === 'ROOM_UPDATED' && event.projectId === 14);
        assert.equal(update.room.lastMessageId, fromPeer.chatMessageId);
        assert.equal(update.room.unreadCount, before.unreadCount + 1);
        assert.ok(events.includes('list changed'));
        assert.equal(session.getRoom(14).messages.length, 0);
        const refreshed = data(await session.listRooms({ size: 1 }));
        assert.equal(refreshed.items[0].projectId, 14);
    } finally {
        stopList();
        stop();
        session.stop();
    }
});

test('filtered room pages are clamped after participation ends', async () => {
    const before = data(await ownerApi.listRooms({ size: 1 }));
    const last = data(await ownerApi.listRooms({ size: 1, page: before.totalCount }));
    const project = readProject(1, last.items[0].projectId);
    try {
        replaceProject({ ...project, members: project.members.map(member => member.userId === owner.userId ? { ...member, active: false } : member) });
        const refreshed = data(await ownerApi.listRooms({ size: 1, page: last.page }));
        assert.equal(refreshed.totalCount, before.totalCount - 1);
        assert.equal(refreshed.page, last.page - 1);
        assert.equal(refreshed.items.length, 1);
        assert.deepEqual(data(await ownerApi.listRooms({ keyword: '일치하지 않는 검색어', page: 99 })), {
            items: [], page: 1, size: 20, totalCount: 0
        });
    } finally {
        replaceProject(project);
    }
});

test('a stale list snapshot cannot restore unread or override a denied room', async () => {
    const snapshot = { ...data(await ownerApi.getRoom(11)), lastMessageId: 5005, lastReadMessageId: 5003, unreadCount: 2 };
    const fake = controlledAdapter(snapshot, [message(5005, 5003)]);
    const session = new ChatSession(owner, fake.adapter);
    session.start();
    const close = session.openRoom(11);
    try {
        await waitFor(() => session.getRoom(11).loaded);
        fake.adapter.markRead = async () => ({ success: true, data: { lastReadMessageId: 5005, lastMessageId: 5005, unreadCount: 0 } });
        await session.markVisible(11, 5005);
        await session.listRooms();
        assert.equal(session.getRoom(11).room.unreadCount, 0);

        const pending = deferred();
        fake.adapter.getRoom = () => pending.promise;
        fake.room({ type: 'ROOM_REMOVED', workspaceId: 1, projectId: 11 });
        await session.listRooms();
        assert.equal(session.getRoom(11).access, 'checking');
        pending.resolve({ success: false, errorCode: 'FORBIDDEN_CHAT_ACCESS', message: 'Denied' });
        await waitFor(() => session.getRoom(11).access === 'denied');
        await session.listRooms();
        assert.equal(session.getRoom(11).room, null);
    } finally {
        close();
        session.stop();
    }
});

test('closed room retries retain access checks and ignore responses from stopped sessions', async () => {
    const summary = data(await ownerApi.getRoom(11));
    const fake = controlledAdapter(summary, []);
    const failure = { success: false, errorCode: 'CHAT_TEMPORARILY_UNAVAILABLE', message: 'Try again' };
    const forbidden = { success: false, errorCode: 'FORBIDDEN_CHAT_ACCESS', message: 'Denied' };
    const session = new ChatSession(owner, fake.adapter);
    session.start();
    try {
        await session.refreshRoom(11);
        fake.adapter.getRoom = async () => failure;
        await session.refreshRoom(11, true);
        assert.equal(session.getClosedRoomAccessStatus(11), 'idle');
        assert.equal(session.getClosedRoomAccessStatus(null), 'failed');
        await session.listRooms();
        assert.equal(session.getRoom(11).access, 'checking');

        const restored = deferred();
        fake.adapter.getRoom = () => restored.promise;
        const retry = session.retryClosedRoomAccess(null);
        assert.equal(session.getClosedRoomAccessStatus(null), 'checking');
        restored.resolve({ success: true, data: summary });
        await retry;
        assert.equal(session.getRoom(11).access, 'allowed');
        assert.equal(session.getClosedRoomAccessStatus(null), 'idle');

        fake.adapter.getRoom = async () => failure;
        await session.refreshRoom(11, true);
        const late = deferred();
        fake.adapter.getRoom = () => late.promise;
        const staleRetry = session.retryClosedRoomAccess(null);
        fake.adapter.getRoom = async () => forbidden;
        await session.refreshRoom(11, true);
        late.resolve({ success: true, data: summary });
        await staleRetry;
        assert.equal(session.getRoom(11).access, 'denied');
        assert.equal(session.getRoom(11).room, null);
        assert.equal(session.getClosedRoomAccessStatus(null), 'idle');

        fake.adapter.getRoom = async () => failure;
        await session.refreshRoom(11, true);
        const abandoned = deferred();
        fake.adapter.getRoom = () => abandoned.promise;
        const oldScopeRetry = session.retryClosedRoomAccess(null);
        session.stop();
        abandoned.resolve({ success: true, data: summary });
        await oldScopeRetry;
        assert.equal(session.getRoom(11).access, 'unknown');
        assert.equal(session.getClosedRoomAccessStatus(null), 'idle');
    } finally {
        session.stop();
    }
});

test('mock failure and reconnect recover the gap without a duplicate, including lost send result', async () => {
    const session = new ChatSession(owner, ownerApi);
    session.start();
    const close = session.openRoom(11);
    try {
        await waitFor(() => session.getRoom(11).loaded);
        failNextMockChatRequest('send-result');
        const clientId = crypto.randomUUID();
        await session.send(11, 'Saved once', clientId);
        assert.equal(session.getRoom(11).pending.length, 0);
        assert.equal(session.getRoom(11).messages.filter(item => item.message === 'Saved once').length, 1);
        assert.equal(session.getRoom(11).messages.at(-1).clientMessageId, clientId);
        assert.equal((await ownerApi.send(11, { clientMessageId: clientId, message: 'Different' })).errorCode, 'CHAT_MESSAGE_ID_CONFLICT');

        const retryId = crypto.randomUUID();
        failNextMockChatRequest('send');
        await session.send(11, 'Saved once', retryId);
        assert.equal(session.getRoom(11).pending[0].clientMessageId, retryId);
        assert.equal(session.getRoom(11).pending[0].message, 'Saved once');
        assert.ok(session.getRoom(11).pending[0].error);
        await session.send(11, 'Saved once', retryId);
        assert.equal(session.getRoom(11).pending.length, 0);
        assert.deepEqual(session.getRoom(11).messages.filter(item => item.message === 'Saved once').map(item => item.clientMessageId), [clientId, retryId]);

        const live = data(await editorApi.send(11, { clientMessageId: crypto.randomUUID(), message: 'Live delivery' }));
        await waitFor(() => session.getRoom(11).messages.some(item => item.chatMessageId === live.chatMessageId));
        setMockChatConnection(owner, false);
        assert.equal(session.getRoom(11).connection, 'disconnected');
        const missed = data(await editorApi.send(11, { clientMessageId: crypto.randomUUID(), message: 'Catch-up delivery' }));
        assert.ok(!session.getRoom(11).messages.some(item => item.chatMessageId === missed.chatMessageId));
        session.reconnect();
        await waitFor(() => session.getRoom(11).connection === 'connected' && session.getRoom(11).messages.some(item => item.chatMessageId === missed.chatMessageId));
        assert.equal(session.getRoom(11).messages.filter(item => item.chatMessageId === missed.chatMessageId).length, 1);
        const last = session.getRoom(11).messages.at(-1).chatMessageId;
        failNextMockChatRequest('read');
        await session.markVisible(11, last);
        assert.ok(session.getRoom(11).errors.read);
        await session.markVisible(11, last, true);
        assert.equal(session.getRoom(11).room.lastReadMessageId, last);
        await ownerApi.markRead(11, 5000);
        assert.equal(data(await ownerApi.getRoom(11)).lastReadMessageId, last);
    } finally {
        close();
        session.stop();
        setMockChatConnection(owner, true);
    }
});

test('send acknowledgements and history reconcile pending messages regardless of arrival order', async () => {
    const harness = controlledAdapter(data(await ownerApi.getRoom(11)), []);
    const session = new ChatSession(owner, harness.adapter);
    const result = deferred();
    harness.adapter.send = () => result.promise;
    session.start();
    const close = session.openRoom(11);
    try {
        await waitFor(() => session.getRoom(11).loaded);
        const uuid = crypto.randomUUID();
        const peer = { ...message(1, null), clientMessageId: uuid, message: 'Same text' };
        const own = { ...message(2, 1), clientMessageId: uuid, senderUserId: owner.userId, message: 'Same text' };
        const sending = session.send(11, own.message, uuid);
        harness.message(peer);
        assert.equal(session.getRoom(11).pending[0].clientMessageId, uuid);
        result.resolve({ success: false, errorCode: 'CHAT_TEMPORARILY_UNAVAILABLE', message: 'Failed' });
        await sending;
        assert.ok(session.getRoom(11).pending[0].error);
        harness.state.messages = [peer, own];
        await session.loadLatest(11);
        assert.equal(session.getRoom(11).pending.length, 0);
        assert.deepEqual(session.getRoom(11).messages.map(item => item.chatMessageId), [1, 2]);

        const next = { ...message(3, 2), senderUserId: owner.userId };
        harness.adapter.send = async () => ({ success: true, data: next });
        await session.send(11, next.message, next.clientMessageId);
        harness.message(next);
        assert.equal(session.getRoom(11).pending.length, 0);
        assert.deepEqual(session.getRoom(11).messages.map(item => item.chatMessageId), [1, 2, 3]);
    } finally {
        close();
        session.stop();
    }
});

test('out-of-order message and delayed read response preserve the new unread message', async () => {
    const snapshot = { ...data(await ownerApi.getRoom(11)), lastMessageId: 5005, lastReadMessageId: 5003, unreadCount: 2 };
    const fake = controlledAdapter(snapshot, [message(5005, 5003)]);
    const read = deferred();
    const gap = deferred();
    const session = new ChatSession(owner, fake.adapter);
    session.start();
    const close = session.openRoom(11);
    try {
        await waitFor(() => session.getRoom(11).loaded);
        fake.adapter.markRead = () => read.promise;
        fake.adapter.getMessages = () => gap.promise;
        const reading = session.markVisible(11, 5005);
        fake.message(message(5009, 5006));
        assert.equal(session.getRoom(11).hasGap, true);
        assert.equal(session.getRoom(11).messages.at(-1).chatMessageId, 5005);
        fake.state.summary = { ...snapshot, lastMessageId: 5009, lastReadMessageId: 5005, unreadCount: 2 };
        gap.resolve({ success: true, data: { messages: [message(5005, 5003), message(5006, 5005), message(5009, 5006)], hasMore: false, nextBeforeMessageId: null } });
        read.resolve({ success: true, data: { lastMessageId: 5005, lastReadMessageId: 5005, unreadCount: 0 } });
        await reading;
        await waitFor(() => !session.getRoom(11).hasGap && session.getRoom(11).room.unreadCount === 2);
        const room = session.getRoom(11);
        assert.equal(room.room.lastReadMessageId, 5005);
        assert.equal(room.room.lastMessageId, 5009);
        assert.deepEqual(room.messages.map(item => item.chatMessageId), [5005, 5006, 5009]);
    } finally {
        close();
        session.stop();
    }
});

test('late room events and overlapping requests do not overwrite current access or archive state', async () => {
    const room = data(await ownerApi.getRoom(11));
    const fake = controlledAdapter(room, []);
    const session = new ChatSession(owner, fake.adapter);
    session.start();
    await session.refreshRoom(11);
    const changed = { type: 'ROOM_STATE_CHANGED', workspaceId: 1, projectId: 11 };
    fake.room(changed);
    fake.room({ ...changed, type: 'ROOM_REMOVED' });
    assert.equal(session.getRoom(11).access, 'checking');
    await waitFor(() => session.getRoom(11).access === 'allowed');
    assert.equal(session.getRoom(11).room.archived, false);
    fake.room({ ...changed, type: 'ROOM_UPDATED', room: { ...room, archived: true } });
    assert.equal(session.getRoom(11).room.archived, false);
    const old = deferred();
    fake.adapter.getRoom = () => old.promise;
    const first = session.refreshRoom(11);
    fake.adapter.getRoom = async () => ({ success: true, data: room });
    await session.refreshRoom(11);
    old.resolve({ success: true, data: { ...room, archived: true } });
    await first;
    assert.equal(session.getRoom(11).room.archived, false);

    const responseBeforeSwitch = deferred();
    fake.adapter.getRoom = () => responseBeforeSwitch.promise;
    const pending = session.refreshRoom(11);
    session.stop();
    const other = new ChatSession({ ...owner, workspaceId: 2 }, fake.adapter);
    other.start();
    other.stop();
    const returned = new ChatSession(owner, { ...fake.adapter, getRoom: async () => ({ success: true, data: room }) });
    returned.start();
    await returned.refreshRoom(11);
    responseBeforeSwitch.resolve({ success: true, data: { ...room, archived: true } });
    await pending;
    assert.equal(session.getRoom(11).access, 'unknown');
    assert.equal(returned.getRoom(11).room.archived, false);
    returned.stop();
});
