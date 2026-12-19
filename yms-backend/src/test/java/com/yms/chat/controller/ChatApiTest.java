package com.yms.chat.controller;

import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import com.yms.auth.service.SessionGrant;
import com.yms.auth.service.SessionIssuanceService;
import com.yms.auth.service.SessionService;
import com.yms.support.MysqlTestConfiguration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "yms.test.api=chat")
@Import(MysqlTestConfiguration.class)
@Sql(scripts = "/db/fixtures/foundation.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ChatApiTest {
    private static final String ROOMS = "/api/workspaces/201/chat-rooms";
    private static final String READ_MESSAGES = "/api/projects/501/messages";
    private static final long LIVE_ROOM = 90501L;
    private static final String LIVE_PROJECT_TOPIC = "/topic/projects/" + LIVE_ROOM;
    private static final String RESULTS = "/user/queue/chat-message-results";
    private static final String UPDATES = "/user/queue/chat-room-updates";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SessionService sessions;

    @Autowired
    private SessionIssuanceService issuances;

    @Autowired
    private JsonMapper json;

    @LocalServerPort
    private int port;

    private SessionGrant owner;
    private SessionGrant worker;
    private SessionGrant adminOutsideRoom;

    @BeforeAll
    void seedRoomsAndConnectUsers() {
        jdbc.update("""
                INSERT INTO user_policy_consents (user_id, policy_version, accepted_at)
                VALUES (101, 'test-v1', CURRENT_TIMESTAMP), (102, 'test-v1', CURRENT_TIMESTAMP),
                       (103, 'test-v1', CURRENT_TIMESTAMP)
                """);
        jdbc.update("""
                INSERT INTO workspace_members (workspace_member_id, workspace_id, user_id, workspace_role, status,
                    joined_at, created_at) VALUES (303, 201, 103, 'ADMIN', 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """);
        jdbc.update("""
                INSERT INTO video_projects (project_id, workspace_id, channel_id, owner_member_id, title,
                    default_video_type, status, created_by_member_id, created_at, updated_at)
                VALUES (90501, 201, 401, 301, 'Realtime Room', 'LONG', 'EDITING', 301, CURRENT_TIMESTAMP,
                        CURRENT_TIMESTAMP)
                """);
        jdbc.update("""
                INSERT INTO project_members (project_member_id, project_id, workspace_member_id, permission_level,
                    is_active, joined_at) VALUES (90601, 90501, 301, 'EDIT', TRUE, CURRENT_TIMESTAMP),
                    (90602, 90501, 302, 'VIEW', TRUE, CURRENT_TIMESTAMP),
                    (90603, 90501, 303, 'edit', TRUE, CURRENT_TIMESTAMP)
                """);
        jdbc.update("""
                INSERT INTO chat_messages (chat_message_id, project_id, sender_project_member_id, client_message_id,
                    message, sent_at)
                VALUES (90001, 501, 601, '723d06bc-46aa-4018-92e5-d071167aadfa', 'Older', '2026-01-10 01:00:00'),
                       (90005, 501, 602, '723d06bc-46aa-4018-92e5-d071167aadfb', 'By me', '2026-01-10 02:00:00'),
                       (90008, 501, 601, '723d06bc-46aa-4018-92e5-d071167aadfd', 'Last 50% Draft', '2026-01-10 03:00:00')
                """);
        owner = grant(101);
        worker = grant(102);
        adminOutsideRoom = grant(103);
    }

    @Test
    void restoresRoomListAndMessageCursorsAndKeepsReadPositionMonotone() throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            JsonNode rooms = request(client, worker, "GET", ROOMS + "?keyword=%20DRAFT%20&page=199&size=1", null, 200)
                    .path("data");
            assertThat(rooms.path("totalCount").longValue()).isEqualTo(1);
            assertThat(rooms.path("page").longValue()).isEqualTo(1);
            JsonNode room = rooms.path("items").path(0);
            assertThat(room.path("lastMessage").stringValue()).isEqualTo("Last 50% Draft");
            assertThat(room.path("lastSenderName").stringValue()).isEqualTo("Owner");
            assertThat(room.path("lastReadMessageId").isNull()).isTrue();
            assertThat(room.path("unreadCount").longValue()).isEqualTo(2);
            JsonNode literal = request(client, worker, "GET", ROOMS + "?keyword=%25", null, 200).path("data");
            assertThat(literal.path("totalCount").longValue()).isEqualTo(1);
            assertThat(request(client, adminOutsideRoom, "GET", ROOMS, null, 200)
                    .path("data").path("totalCount").longValue()).isZero();
            assertThat(request(client, adminOutsideRoom, "GET", ROOMS + "/501", null, 403)
                    .path("errorCode").stringValue()).isEqualTo("FORBIDDEN_CHAT_ACCESS");
            assertThat(request(client, adminOutsideRoom, "GET", ROOMS + "/" + LIVE_ROOM, null, 403)
                    .path("errorCode").stringValue()).isEqualTo("FORBIDDEN_CHAT_ACCESS");
            assertThat(request(client, adminOutsideRoom, "GET", "/api/projects/" + LIVE_ROOM + "/messages", null, 403)
                    .path("errorCode").stringValue()).isEqualTo("FORBIDDEN_CHAT_ACCESS");
            assertThat(request(client, worker, "GET", "/api/workspaces/202/chat-rooms/501", null, 403)
                    .path("errorCode").stringValue()).isEqualTo("FORBIDDEN_CHAT_ACCESS");
            assertThat(request(client, worker, "GET", ROOMS + "?size=101", null, 400)
                    .path("errorCode").stringValue()).isEqualTo("INVALID_INPUT_VALUE");

            JsonNode page = request(client, worker, "GET", READ_MESSAGES + "?size=2", null, 200).path("data");
            assertThat(page.path("nextBeforeMessageId").longValue()).isEqualTo(90005);
            assertThat(page.path("hasMore").booleanValue()).isTrue();
            assertThat(page.path("messages").path(0).path("chatMessageId").longValue()).isEqualTo(90005);
            assertThat(page.path("messages").path(0).path("previousMessageId").longValue()).isEqualTo(90001);
            assertThat(page.path("messages").path(1).path("previousMessageId").longValue()).isEqualTo(90005);
            JsonNode earlier = request(client, worker, "GET", READ_MESSAGES + "?size=2&beforeMessageId=90005",
                    null, 200).path("data");
            assertThat(earlier.path("messages").path(0).path("previousMessageId").isNull()).isTrue();
            assertThat(earlier.path("nextBeforeMessageId").isNull()).isTrue();
            assertThat(earlier.path("hasMore").booleanValue()).isFalse();

            jdbc.update("""
                    INSERT INTO notifications (user_id, workspace_id, actor_user_id, project_id, notification_type,
                                               message_summary, created_at)
                    VALUES (102, 201, 101, 501, 'TASK_UPDATE', 'Task', CURRENT_TIMESTAMP)
                         , (102, 201, 101, 501, 'NEW_CHAT', 'Older', CURRENT_TIMESTAMP)
                         , (102, 201, 101, 501, 'NEW_CHAT', 'Last 50% Draft', CURRENT_TIMESTAMP)
                    """);
            String inbox = "/api/notifications?unreadOnly=true";
            JsonNode before = request(client, worker, "GET", inbox, null, 200).path("data");
            assertThat(before.path("unreadCount").longValue()).isEqualTo(2);
            assertThat(before.path("notifications").size()).isEqualTo(2);
            JsonNode latest = before.path("notifications").path(0);
            assertThat(latest.path("messageSummary").stringValue()).isEqualTo("Last 50% Draft");
            assertThat(latest.path("chatUnreadCount").longValue()).isEqualTo(2);
            long olderId = jdbc.queryForObject("""
                    SELECT MIN(notification_id) FROM notifications
                     WHERE user_id = 102 AND project_id = 501 AND notification_type = 'NEW_CHAT'
                    """, Long.class);
            request(client, worker, "PATCH", "/api/notifications/" + olderId + "/read", null, 200);
            assertThat(request(client, worker, "GET", inbox, null, 200).path("data")).isEqualTo(before);
            JsonNode read = markRead(client, 90005L);
            assertThat(read.path("lastReadMessageId").longValue()).isEqualTo(90005);
            assertThat(read.path("lastMessageId").longValue()).isEqualTo(90008);
            assertThat(read.path("unreadCount").longValue()).isEqualTo(1);
            assertThat(markRead(client, 90001L)).isEqualTo(read);
            JsonNode partial = request(client, worker, "GET", inbox, null, 200).path("data");
            assertThat(partial.path("notifications").path(0).path("chatUnreadCount").longValue()).isOne();
            assertThat(request(client, worker, "PATCH", READ_MESSAGES + "/read", "{\"lastReadMessageId\":90998}", 400)
                    .path("errorCode").stringValue()).isEqualTo("INVALID_INPUT_VALUE");
            assertThat(markRead(client, 90008L).path("unreadCount").longValue()).isZero();
            JsonNode after = request(client, worker, "GET", inbox, null, 200).path("data");
            assertThat(after.path("unreadCount").longValue()).isOne();
            assertThat(after.path("notifications").path(0).path("notificationType").stringValue())
                    .isEqualTo("TASK_UPDATE");
            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM notifications
                     WHERE user_id = 102 AND project_id = 501 AND notification_type = 'NEW_CHAT' AND read_at IS NULL
                    """, Long.class)).isZero();
            // 이전 버전에서는 채팅만 읽고 알림은 미확인 상태로 남을 수 있었다.
            jdbc.update("UPDATE notifications SET read_at = NULL WHERE user_id = 102 AND project_id = 501");
            JsonNode history = request(client, worker, "GET", "/api/notifications?unreadOnly=false", null, 200)
                    .path("data");
            assertThat(history.path("unreadCount").longValue()).isOne();
            assertThat(history.path("notifications").size()).isEqualTo(2);
            assertThat(history.path("notifications").path(0).path("read").booleanValue()).isTrue();
        }
    }

    @Test
    void refreshesGlobalInboxWithoutRoomSubscriptionOnMemberRemovalAndProjectDeletion() throws Exception {
        try (HttpClient client = HttpClient.newHttpClient(); StompSocket recipient = socket(client, worker)) {
            recipient.subscribe("/user/queue/notifications", "");
            for (long id : List.of(90701L, 90702L)) {
                jdbc.update("""
                        INSERT INTO video_projects (project_id, workspace_id, channel_id, owner_member_id, title
                                                  , default_video_type, status, created_by_member_id, created_at, updated_at)
                        VALUES (?, 201, 401, 301, 'Access change', 'LONG', 'EDITING', 301, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                        """, id);
                jdbc.update("""
                        INSERT INTO project_members (project_member_id, project_id, workspace_member_id
                                                   , permission_level, is_active, joined_at)
                        VALUES (?, ?, 301, 'EDIT', TRUE, CURRENT_TIMESTAMP)
                             , (?, ?, 302, 'VIEW', TRUE, CURRENT_TIMESTAMP)
                        """, id, id, id + 10, id);
                jdbc.update("""
                        INSERT INTO chat_messages (project_id, sender_project_member_id, client_message_id, message, sent_at)
                        VALUES (?, ?, UUID(), 'Unread', CURRENT_TIMESTAMP)
                        """, id, id);
                jdbc.update("""
                        INSERT INTO notifications (user_id, workspace_id, actor_user_id, project_id
                                                 , notification_type, message_summary, created_at)
                        VALUES (102, 201, 101, ?, 'NEW_CHAT', 'Unread', CURRENT_TIMESTAMP)
                        """, id);
                String path = "/api/projects/" + id;
                String inbox = "/api/notifications?unreadOnly=true";
                JsonNode before = request(client, worker, "GET", inbox, null, 200).path("data");
                assertThat(before.path("unreadCount").longValue()).isPositive();
                if (id == 90701L) {
                    request(client, owner, "DELETE", path + "/members/" + (id + 10), null, 200);
                } else {
                    request(client, owner, "DELETE", path, "{\"expectedVersion\":0}", 200);
                }
                JsonNode signal = body(recipient.frames.next());
                assertThat(signal.size()).isEqualTo(2);
                assertThat(signal.path("success").booleanValue()).isTrue();
                assertThat(signal.path("type").stringValue()).isEqualTo("CHAT_ACCESS_LOST");
                JsonNode after = request(client, worker, "GET", inbox, null, 200).path("data");
                assertThat(after.path("unreadCount").longValue()).isEqualTo(before.path("unreadCount").longValue() - 1);
                assertThat(after.path("notifications").size()).isEqualTo(before.path("notifications").size() - 1);
            }
        } finally {
            jdbc.update("DELETE FROM notifications WHERE project_id IN (90701, 90702)");
        }
    }

    @Test
    void deniesTopicSubscriptionForNoncanonicalProjectPermission() throws Exception {
        try (HttpClient client = HttpClient.newHttpClient(); StompSocket subscriber = socket(client, adminOutsideRoom)) {
            String id = UUID.randomUUID().toString();
            subscriber.send("SUBSCRIBE\nid:" + id + "\ndestination:" + LIVE_PROJECT_TOPIC + "\n\n\0");
            JsonNode acknowledgement = body(subscriber.frames.next());
            assertThat(acknowledgement.path("subscriptionId").stringValue()).isEqualTo(id);
            assertThat(acknowledgement.path("errorCode").stringValue()).isEqualTo("FORBIDDEN_CHAT_ACCESS");
        }
    }

    @Test
    void sendsAfterCommitAndDeduplicatesRetriesFromViewParticipantEvenAfterArchive() throws Exception {
        try (HttpClient client = HttpClient.newHttpClient();
                StompSocket sender = socket(client, worker); StompSocket retryingTab = socket(client, worker);
                StompSocket recipient = socket(client, owner)) {
            String resultSub = sender.subscribe(RESULTS, "");
            String retryingSub = retryingTab.subscribe(RESULTS, "");
            String senderRoomSub = sender.subscribe(UPDATES, "workspaceId:201\n");
            String topicSub = recipient.subscribe(LIVE_PROJECT_TOPIC, "");
            String roomSub = recipient.subscribe(UPDATES, "workspaceId:201\n");
            String noticeSub = recipient.subscribe("/user/queue/notifications", "");
            String clientMessageId = "733d06bc-46aa-4018-92e5-d071167aadff";
            sender.sendChat(clientMessageId.toUpperCase(Locale.ROOT), "   Ready for Review  ");
            retryingTab.sendChat(clientMessageId, "Ready for Review");

            JsonNode roomResult = null;
            JsonNode sendResult = null;
            for (int i = 0; i < 2; i++) {
                String frame = sender.frames.next();
                if (frame.contains("subscription:" + resultSub)) {
                    sendResult = body(frame);
                } else if (frame.contains("subscription:" + senderRoomSub)) {
                    roomResult = body(frame);
                }
            }
            assertThat(sendResult).isNotNull();
            assertThat(roomResult).isNotNull();
            assertThat(sendResult.path("clientMessageId").stringValue()).isEqualTo(clientMessageId);
            assertThat(sendResult.path("success").booleanValue()).isTrue();
            JsonNode message = sendResult.path("data");
            long messageId = message.path("chatMessageId").longValue();
            assertThat(messageId).isPositive();
            assertThat(message.path("previousMessageId").isNull()).isTrue();
            assertThat(message.path("senderUserId").longValue()).isEqualTo(102);
            assertThat(message.path("message").stringValue()).isEqualTo("Ready for Review");
            assertThat(roomResult.path("room").path("unreadCount").longValue()).isZero();
            String retryResult = retryingTab.frames.next();
            assertThat(retryResult).contains("subscription:" + retryingSub);
            assertThat(body(retryResult)).isEqualTo(sendResult);

            boolean topicArrived = false;
            boolean roomArrived = false;
            boolean noticeArrived = false;
            for (int i = 0; i < 3; i++) {
                String frame = recipient.frames.next();
                if (frame.contains("subscription:" + topicSub)) {
                    assertThat(body(frame)).isEqualTo(message);
                    topicArrived = true;
                } else if (frame.contains("subscription:" + roomSub)) {
                    JsonNode update = body(frame);
                    assertThat(update.path("type").stringValue()).isEqualTo("ROOM_UPDATED");
                    assertThat(update.path("room").path("lastMessageId").longValue()).isEqualTo(messageId);
                    assertThat(update.path("room").path("unreadCount").longValue()).isEqualTo(1);
                    roomArrived = true;
                } else if (frame.contains("subscription:" + noticeSub)) {
                    assertThat(frame).contains("NEW_CHAT", "Ready for Review");
                    noticeArrived = true;
                }
            }
            assertThat(topicArrived && roomArrived && noticeArrived).isTrue();

            jdbc.update("""
                    UPDATE video_projects SET status = 'UPLOADED', archived_by_member_id = 301,
                        archived_at = CURRENT_TIMESTAMP WHERE project_id = 90501
                    """);
            sender.sendChat(clientMessageId, "Ready for Review");
            assertThat(body(sender.frames.next()).path("data")).isEqualTo(message);
            sender.sendChat(clientMessageId, "Different body");
            assertThat(body(sender.frames.next()).path("errorCode").stringValue()).isEqualTo("CHAT_MESSAGE_ID_CONFLICT");
            sender.sendChat(UUID.randomUUID().toString(), "No new messages");
            assertThat(body(sender.frames.next()).path("errorCode").stringValue())
                    .isEqualTo("ARCHIVED_PROJECT_CHAT_SEND_FORBIDDEN");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_messages WHERE project_id = ?", Long.class,
                    LIVE_ROOM)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notifications WHERE project_id = ?", Long.class,
                    LIVE_ROOM)).isEqualTo(1);
            assertThat(recipient.frames.received.poll(350, TimeUnit.MILLISECONDS)).isNull();

            assertThat(request(client, adminOutsideRoom, "PATCH", "/api/projects/" + LIVE_ROOM + "/messages/read",
                    "{\"lastReadMessageId\":" + messageId + "}", 403).path("errorCode").stringValue())
                    .isEqualTo("FORBIDDEN_CHAT_ACCESS");
            JsonNode archived = request(client, owner, "GET", ROOMS + "/" + LIVE_ROOM, null, 200).path("data");
            assertThat(archived.path("archived").booleanValue()).isTrue();
            JsonNode read = request(client, owner, "PATCH", "/api/projects/" + LIVE_ROOM + "/messages/read",
                    "{\"lastReadMessageId\":" + messageId + "}", 200).path("data");
            assertThat(read.path("unreadCount").longValue()).isZero();
            JsonNode first = body(recipient.frames.next());
            JsonNode second = body(recipient.frames.next());
            assertThat(List.of(first.path("type").stringValue(), second.path("type").stringValue()))
                    .containsExactlyInAnyOrder("ROOM_UPDATED", "CHAT_READ");
            JsonNode updated = first.has("room") ? first : second;
            assertThat(updated.path("room").path("lastReadMessageId").longValue()).isEqualTo(messageId);
            assertThat(sender.frames.received.poll(350, TimeUnit.MILLISECONDS)).isNull();
        }
    }

    private JsonNode markRead(HttpClient client, long messageId) throws Exception {
        return request(client, worker, "PATCH", READ_MESSAGES + "/read", "{\"lastReadMessageId\":" + messageId + "}",
                200).path("data");
    }

    private SessionGrant grant(long userId) {
        return sessions.issue(issuances.prepare(InetAddress.getLoopbackAddress()), sessions.captureReplacement(null),
                userId, "EMAIL_PASSWORD");
    }

    private JsonNode request(HttpClient client, SessionGrant user, String method, String path, String body, int status)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer " + user.accessToken());
        HttpRequest.BodyPublisher publisher = body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body);
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        HttpResponse<String> response = client.send(request.method(method, publisher).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        return json.readTree(response.body());
    }

    private StompSocket socket(HttpClient client, SessionGrant grant) throws Exception {
        StompFrames frames = new StompFrames();
        WebSocket connection = client.newWebSocketBuilder().header("Origin", "http://localhost:5173")
                .subprotocols("v12.stomp").buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws"), frames)
                .get(5, TimeUnit.SECONDS);
        StompSocket socket = new StompSocket(connection, frames);
        socket.send("CONNECT\naccept-version:1.2\nhost:localhost\nheart-beat:0,0\nAuthorization:Bearer "
                + grant.accessToken() + "\n\n\0");
        assertThat(frames.next()).startsWith("CONNECTED");
        socket.subscribe("/user/queue/subscription-status", "");
        return socket;
    }

    private JsonNode body(String frame) {
        return json.readTree(frame.substring(frame.indexOf("\n\n") + 2));
    }

    private record StompSocket(WebSocket socket, StompFrames frames) implements AutoCloseable {
        private void send(String frame) throws Exception {
            socket.sendText(frame, true).get(5, TimeUnit.SECONDS);
        }

        private String subscribe(String destination, String extraHeaders) throws Exception {
            String id = UUID.randomUUID().toString();
            send("SUBSCRIBE\nid:" + id + "\ndestination:" + destination + "\n" + extraHeaders + "\n\0");
            assertThat(frames.next()).contains(id, "READY");
            return id;
        }

        private void sendChat(String clientId, String message) throws Exception {
            send("SEND\ndestination:/app/projects/" + LIVE_ROOM + "/messages\ncontent-type:application/json\n\n"
                    + "{\"clientMessageId\":\"" + clientId + "\",\"message\":\"" + message + "\"}\0");
        }

        @Override
        public void close() {
            socket.abort();
        }
    }

    private static final class StompFrames implements WebSocket.Listener {
        private final BlockingQueue<String> received = new LinkedBlockingQueue<>();
        private final StringBuilder pending = new StringBuilder();

        @Override
        public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
            accept(data);
            socket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onBinary(WebSocket socket, ByteBuffer data, boolean last) {
            accept(StandardCharsets.UTF_8.decode(data));
            socket.request(1);
            return null;
        }

        private void accept(CharSequence data) {
            pending.append(data);
            for (int delimiter = pending.indexOf("\0"); delimiter >= 0; delimiter = pending.indexOf("\0")) {
                received.add(pending.substring(0, delimiter).stripLeading());
                pending.delete(0, delimiter + 1);
            }
        }

        private String next() throws InterruptedException {
            String frame = received.poll(10, TimeUnit.SECONDS);
            assertThat(frame).as("received a STOMP frame").isNotNull();
            return frame;
        }
    }
}
