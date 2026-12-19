package com.yms.notification.controller;

import java.net.InetAddress;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

import com.yms.auth.service.SessionGrant;
import com.yms.auth.service.SessionIssuanceService;
import com.yms.auth.service.SessionService;
import com.yms.support.ApiTestClient;
import com.yms.support.MysqlTestConfiguration;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "yms.test.api=notification-inbox")
@Import({MysqlTestConfiguration.class, NotificationApiTest.InboxInspectionConfiguration.class})
@Sql(scripts = "/db/fixtures/foundation.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class NotificationApiTest {
    private static final String INBOX = "/api/notifications";

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private SessionService sessions;
    @Autowired
    private SessionIssuanceService issuances;
    @Autowired
    private JsonMapper json;
    @Autowired
    private PlatformTransactionManager transactions;
    @Autowired
    private InboxPageProbe inboxPageProbe;
    @LocalServerPort
    private int port;

    @BeforeEach
    void consent() {
        jdbc.update("""
                INSERT IGNORE INTO user_policy_consents (user_id, policy_version, accepted_at)
                VALUES (101, 'test-v1', CURRENT_TIMESTAMP), (102, 'test-v1', CURRENT_TIMESTAMP),
                       (103, 'test-v1', CURRENT_TIMESTAMP)
                """);
    }

    @Test
    void selectsOneLatestChatBeforeApplyingCursorEvenWhenOlderRowsAreUnread() throws Exception {
        jdbc.update("""
                INSERT INTO notifications (notification_id, user_id, workspace_id, actor_user_id, project_id,
                                           notification_type, message_summary, created_at, read_at)
                VALUES (83401, 103, 201, 101, 501, 'TASK_UPDATE', 'task', CURRENT_TIMESTAMP, NULL)
                     , (83402, 103, 201, 101, 501, 'NEW_CHAT', 'old', CURRENT_TIMESTAMP, NULL)
                     , (83403, 103, 201, 102, 501, 'NEW_CHAT', 'latest', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """);
        SessionGrant user = session(103);
        String query = INBOX + "?workspaceId=201&unreadOnly=false&limit=1";
        try (ApiTestClient client = new ApiTestClient(port, json)) {
            JsonNode first = client.request(user, "GET", query, null, 200).path("data");
            assertThat(first.path("unreadCount").longValue()).isOne();
            assertThat(first.path("notifications").path(0).path("notificationId").longValue()).isEqualTo(83403);
            JsonNode next = client.request(user, "GET", query + cursor(first), null, 200).path("data");
            assertThat(next.path("notifications").path(0).path("notificationId").longValue()).isEqualTo(83401);
        } finally {
            jdbc.update("DELETE FROM notifications WHERE notification_id BETWEEN 83401 AND 83403");
        }
    }

    @Test
    void preservesOwnedNotificationCursorCountsAndFirstReadTimestamp() throws Exception {
        jdbc.update("""
                INSERT INTO notifications (notification_id, user_id, workspace_id, actor_user_id, project_id,
                                           notification_type, message_summary, created_at, read_at)
                VALUES (83001, 101, 201, 102, 501, 'TASK_UPDATE', 'older ID', '2026-01-10 00:00:00', NULL),
                       (83002, 101, 201, 102, 501, 'TASK_UPDATE', 'newer ID', '2026-01-10 00:00:00', NULL),
                       (83003, 102, 201, 101, 501, 'NEW_CHAT', 'another user', '2026-01-10 00:00:00', NULL),
                       (83004, 101, 201, 102, 501, 'NEW_CHAT', 'already read', '2026-01-09 00:00:00',
                        '2026-01-09 01:30:00')
                """);
        for (int i = 0; i < 101; i++) {
            jdbc.update("""
                    INSERT INTO notifications (notification_id, user_id, workspace_id, actor_user_id, project_id,
                                               notification_type, message_summary, created_at, read_at)
                    VALUES (?, 101, 201, 102, 501, 'TASK_UPDATE', 'batch', '2026-01-08 00:00:00', NULL)
                    """, 83100 + i);
        }
        SessionGrant owner = session(101);
        try (ApiTestClient client = new ApiTestClient(port, json)) {
            JsonNode first = client.request(owner, "GET", INBOX + "?limit=1&workspaceId=201", null, 200).path("data");
            assertThat(first.path("unreadCount").longValue()).isEqualTo(103);
            JsonNode notification = first.path("notifications").path(0);
            assertThat(notification.path("notificationId").longValue()).isEqualTo(83002L);
            assertThat(notification.path("taskId").isNull()).isTrue();
            assertThat(notification.path("senderName").stringValue()).isEqualTo("Worker");
            assertThat(notification.has("userId")).isFalse();
            JsonNode second = client.request(owner, "GET", INBOX + "?limit=100&workspaceId=201"
                    + cursor(first), null, 200).path("data");
            assertThat(second.path("notifications").path(0).path("notificationId").longValue()).isEqualTo(83001L);
            assertThat(second.path("notifications").size()).isEqualTo(100);
            JsonNode third = client.request(owner, "GET", INBOX + "?limit=100&workspaceId=201"
                    + cursor(second), null, 200).path("data");
            assertThat(third.path("notifications").size()).isEqualTo(2);
            assertThat(third.path("unreadCount").longValue()).isEqualTo(103);
            assertThat(third.path("nextCursor").isNull()).isTrue();
            client.error(client.send(owner, "GET", INBOX + "?beforeNotificationId=83001", null), 400, "INVALID_INPUT_VALUE");
            client.error(client.send(owner, "GET", INBOX + "?beforeNotificationId=", null), 400, "INVALID_INPUT_VALUE");
            client.error(client.send(owner, "GET", INBOX + "?limit=", null), 400, "INVALID_INPUT_VALUE");
            client.error(client.send(owner, "PATCH", INBOX + "/read-all?workspaceId=", null), 400, "INVALID_INPUT_VALUE");
            assertThat(readAt(83002)).isNull();
            client.error(client.send(owner, "PATCH", INBOX + "/83003/read", null), 404, "NOTIFICATION_NOT_FOUND");
            String previouslyRead = readAt(83004);
            assertThat(client.request(owner, "PATCH", INBOX + "/83004/read", null, 200).toString())
                    .isEqualTo("{\"success\":true}");
            client.request(owner, "PATCH", INBOX + "/read-all?workspaceId=201", null, 200);
            assertThat(readAt(83004)).isEqualTo(previouslyRead);
            assertThat(readAt(83003)).isNull();
            assertThat(client.request(owner, "GET", INBOX, null, 200).path("data").path("unreadCount").intValue())
                    .isZero();
        }
    }

    @Test
    void workspaceReadAllLeavesOtherWorkspacesAndUnscopedNotificationsUnread() throws Exception {
        jdbc.update("""
                INSERT INTO workspaces (workspace_id, name, is_deleted, created_at)
                VALUES (83200, 'Second workspace', FALSE, '2026-01-14 00:00:00')
                """);
        jdbc.update("""
                INSERT INTO workspace_members (workspace_member_id, workspace_id, user_id, workspace_role,
                                               status, joined_at, created_at)
                VALUES (83200, 83200, 101, 'OWNER', 'ACTIVE', '2026-01-14 00:00:00', '2026-01-14 00:00:00')
                """);
        jdbc.update("""
                INSERT INTO workspace_invitations
                    (workspace_invitation_id, workspace_id, email, invited_user_id, invited_by_member_id, status, sent_at)
                VALUES (83201, 201, 'outsider@example.test', 103, 301, 'PENDING', '2026-01-14 00:00:00')
                     , (83202, 83200, 'outsider@example.test', 103, 83200, 'PENDING', '2026-01-14 00:00:00')
                     , (83203, 201, 'outsider@example.test', 103, 301, 'PENDING', '2026-01-14 00:00:00')
                """);
        jdbc.update("""
                INSERT INTO notifications
                    (notification_id, user_id, workspace_id, notification_type, workspace_invitation_id,
                     message_summary, created_at)
                VALUES (83201, 103, 201, 'WORKSPACE_INVITATION', 83201, 'First', '2026-01-14 00:00:00')
                     , (83202, 103, 83200, 'WORKSPACE_INVITATION', 83202, 'Second', '2026-01-14 00:00:00')
                     , (83203, 103, NULL, 'WORKSPACE_INVITATION', 83203, 'Unscoped', '2026-01-14 00:00:00')
                """);
        SessionGrant user = session(103);
        try (ApiTestClient client = new ApiTestClient(port, json)) {
            JsonNode scoped = client.data(client.send(user, "GET", INBOX + "?workspaceId=201", null), 200);
            assertThat(scoped.path("unreadCount").intValue()).isOne();
            assertThat(scoped.path("notifications").path(0).path("notificationId").longValue()).isEqualTo(83201L);

            JsonNode offsetCursor = client.data(client.send(user, "GET", INBOX
                    + "?beforeTimestamp=2026-01-14T09%3A00%3A00%2B09%3A00&beforeNotificationId=83203", null), 200);
            assertThat(offsetCursor.path("unreadCount").intValue()).isEqualTo(3);
            assertThat(offsetCursor.path("notifications").size()).isEqualTo(2);
            assertThat(offsetCursor.path("notifications").path(0).path("notificationId").longValue()).isEqualTo(83202L);

            client.request(user, "PATCH", INBOX + "/read-all?workspaceId=201", null, 200);
            assertThat(readAt(83201L)).isNotNull();
            assertThat(readAt(83202L)).isNull();
            assertThat(readAt(83203L)).isNull();
            JsonNode listing = client.data(client.send(user, "GET", INBOX + "?unreadOnly=false", null), 200);
            assertThat(listing.path("unreadCount").intValue()).isEqualTo(2);
            assertThat(listing.path("notifications").size()).isEqualTo(3);
            assertThat(listing.path("notifications").path(0).path("workspaceId").isNull()).isTrue();
            assertThat(listing.path("notifications").path(2).path("read").booleanValue()).isTrue();
        }
    }

    @Test
    void unreadCountAndPageUseTheSameSnapshotDuringCommittedChanges() throws Exception {
        insertUnread(83301);
        SessionGrant user = session(102);
        String listing = INBOX + "?workspaceId=201&unreadOnly=true";
        TransactionTemplate writer = new TransactionTemplate(transactions);
        writer.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        try (ApiTestClient client = new ApiTestClient(port, json)) {
            JsonNode before = client.data(client.send(user, "GET", listing, null), 200);
            assertThat(before.path("notifications").path(0).path("notificationId").longValue()).isEqualTo(83301L);

            // 두 조회 사이의 정확한 지점에 별도 트랜잭션을 커밋합니다.
            inboxPageProbe.beforeNextPage(() -> writer.executeWithoutResult(status -> {
                jdbc.update("UPDATE notifications SET read_at = CURRENT_TIMESTAMP WHERE notification_id = ?", 83301);
                insertUnread(83302);
                insertUnread(83303);
            }));
            JsonNode concurrent = client.data(client.send(user, "GET", listing, null), 200);
            assertThat(concurrent).isEqualTo(before);

            JsonNode after = client.data(client.send(user, "GET", listing, null), 200);
            assertThat(after.path("unreadCount").longValue()).isEqualTo(before.path("unreadCount").longValue() + 1);
            assertThat(after.path("notifications").path(0).path("notificationId").longValue()).isEqualTo(83303L);
            assertThat(after.path("notifications").path(1).path("notificationId").longValue()).isEqualTo(83302L);
        } finally {
            inboxPageProbe.clear();
            jdbc.update("DELETE FROM notifications WHERE notification_id IN (83301, 83302, 83303)");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "limit=0", "limit=101", "limit=-1", "workspaceId=9223372036854775808",
            "workspaceId=0", "unreadOnly=1", "beforeTimestamp=2026-01-14T00%3A00%3A00&beforeNotificationId=10",
            "beforeTimestamp=2026-02-30T00%3A00%3A00Z&beforeNotificationId=10"
    })
    void rejectsInvalidQueryBoundaries(String query) throws Exception {
        try (ApiTestClient client = new ApiTestClient(port, json)) {
            client.error(client.send(session(102), "GET", INBOX + "?" + query, null), 400, "INVALID_INPUT_VALUE");
        }
    }

    private String readAt(long id) {
        return jdbc.queryForObject("SELECT read_at FROM notifications WHERE notification_id = ?", String.class, id);
    }

    private void insertUnread(long id) {
        jdbc.update("""
                INSERT INTO notifications (notification_id, user_id, workspace_id, actor_user_id, project_id,
                                           notification_type, message_summary, created_at)
                VALUES (?, 102, 201, 101, 501, 'TASK_UPDATE', 'snapshot', '2026-01-18 00:00:00')
                """, id);
    }

    private static String cursor(JsonNode page) {
        JsonNode next = page.path("nextCursor");
        return "&beforeTimestamp=" + URLEncoder.encode(next.path("timestamp").stringValue(), StandardCharsets.UTF_8)
                + "&beforeNotificationId=" + next.path("notificationId").longValue();
    }

    private SessionGrant session(long userId) {
        return sessions.issue(issuances.prepare(InetAddress.getLoopbackAddress()),
                sessions.captureReplacement(null), userId, "EMAIL_PASSWORD");
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class InboxInspectionConfiguration {
        @Bean
        InboxPageProbe inboxPageProbe() {
            return new InboxPageProbe();
        }

        @Bean
        HibernatePropertiesCustomizer inboxInspection(InboxPageProbe probe) {
            return properties -> properties.put("hibernate.session_factory.statement_inspector", probe);
        }
    }

    static final class InboxPageProbe implements StatementInspector {
        private final transient AtomicReference<Runnable> nextWrite = new AtomicReference<>();

        void beforeNextPage(Runnable action) {
            nextWrite.set(action);
        }

        void clear() {
            nextWrite.set(null);
        }

        @Override
        public String inspect(String sql) {
            String query = sql.toLowerCase(Locale.ROOT);
            if (query.contains(" from notifications ") && query.contains(" order by ")) {
                Runnable action = nextWrite.getAndSet(null);
                if (action != null) {
                    action.run();
                }
            }
            return sql;
        }
    }
}
