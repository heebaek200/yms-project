package com.yms;

import java.net.InetAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import com.yms.auth.service.SessionGrant;
import com.yms.auth.service.SessionIssuanceService;
import com.yms.auth.service.SessionService;
import com.yms.projectgroup.service.ProjectGroupService;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "yms.test.api=ledger-inbox")
@Import({MysqlFoundationTest.Database.class, NotificationFinanceApiTest.LockInspectionConfiguration.class})
@Sql(scripts = "/db/fixtures/foundation.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class NotificationFinanceApiTest {
    private static final String ROOT = "/api/workspaces/201";
    private static final String INBOX = "/api/notifications";
    private static final String EXPENSE = """
            {"scopeType":"PROJECT","projectId":501,"expenseType":"STUDIO","amount":"100.2",
             "occurredOn":"2026-01-10","memo":" studio "}
            """;
    private static final String REVENUE = """
            {"scopeType":"CHANNEL","channelId":401,"revenueType":"SPONSORSHIP","amount":"1000",
             "occurredOn":"2026-01-10"}
            """;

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
    private ProjectGroupService projectGroups;
    @Autowired
    private GroupLockProbe groupLockProbe;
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
    void preservesOwnedNotificationCursorCountsAndFirstReadTimestamp() throws Exception {
        jdbc.update("""
                INSERT INTO notifications (notification_id, user_id, workspace_id, actor_user_id, project_id,
                                           notification_type, message_summary, created_at, read_at)
                VALUES (83001, 101, 201, 102, 501, 'NEW_CHAT', 'older ID', '2026-01-10 00:00:00', NULL),
                       (83002, 101, 201, 102, 501, 'NEW_CHAT', 'newer ID', '2026-01-10 00:00:00', NULL),
                       (83003, 102, 201, 101, 501, 'NEW_CHAT', 'another user', '2026-01-10 00:00:00', NULL),
                       (83004, 101, 201, 102, 501, 'NEW_CHAT', 'already read', '2026-01-09 00:00:00',
                        '2026-01-09 01:30:00')
                """);
        for (int i = 0; i < 101; i++) {
            jdbc.update("""
                    INSERT INTO notifications (notification_id, user_id, workspace_id, actor_user_id, project_id,
                                               notification_type, message_summary, created_at, read_at)
                    VALUES (?, 101, 201, 102, 501, 'NEW_CHAT', 'batch', '2026-01-08 00:00:00', NULL)
                    """, 83100 + i);
        }
        SessionGrant owner = session(101);
        try (HttpClient client = HttpClient.newHttpClient()) {
            JsonNode first = call(client, owner, "GET", INBOX + "?limit=1&workspaceId=201", null, 200).path("data");
            assertThat(first.path("unreadCount").longValue()).isEqualTo(103);
            JsonNode notification = first.path("notifications").path(0);
            assertThat(notification.path("notificationId").longValue()).isEqualTo(83002L);
            assertThat(notification.path("taskId").isNull()).isTrue();
            assertThat(notification.path("senderName").stringValue()).isEqualTo("Worker");
            assertThat(notification.has("userId")).isFalse();
            JsonNode second = call(client, owner, "GET", INBOX + "?limit=100&workspaceId=201"
                    + cursor(first), null, 200).path("data");
            assertThat(second.path("notifications").path(0).path("notificationId").longValue()).isEqualTo(83001L);
            assertThat(second.path("notifications").size()).isEqualTo(100);
            JsonNode third = call(client, owner, "GET", INBOX + "?limit=100&workspaceId=201"
                    + cursor(second), null, 200).path("data");
            assertThat(third.path("notifications").size()).isEqualTo(2);
            assertThat(third.path("unreadCount").longValue()).isEqualTo(103);
            assertThat(third.path("nextCursor").isNull()).isTrue();
            rejects(client, owner, "GET", INBOX + "?beforeNotificationId=83001", null, 400, "INVALID_INPUT_VALUE");
            rejects(client, owner, "GET", INBOX + "?beforeNotificationId=", null, 400, "INVALID_INPUT_VALUE");
            rejects(client, owner, "GET", INBOX + "?limit=", null, 400, "INVALID_INPUT_VALUE");
            rejects(client, owner, "PATCH", INBOX + "/read-all?workspaceId=", null, 400, "INVALID_INPUT_VALUE");
            assertThat(readAt(83002)).isNull();
            rejects(client, owner, "PATCH", INBOX + "/83003/read", null, 404, "NOTIFICATION_NOT_FOUND");
            String previouslyRead = readAt(83004);
            assertThat(call(client, owner, "PATCH", INBOX + "/83004/read", null, 200).toString())
                    .isEqualTo("{\"success\":true}");
            call(client, owner, "PATCH", INBOX + "/read-all?workspaceId=201", null, 200);
            assertThat(readAt(83004)).isEqualTo(previouslyRead);
            assertThat(readAt(83003)).isNull();
            assertThat(call(client, owner, "GET", INBOX, null, 200).path("data").path("unreadCount").intValue())
                    .isZero();
        }
    }

    @Test
    void ledgerGuardsVersionTypesDirectScopeAndDeletedProjectHistory() throws Exception {
        SessionGrant owner = session(101);
        SessionGrant member = session(102);
        SessionGrant outsider = session(103);
        try (HttpClient client = HttpClient.newHttpClient()) {
            String expenses = ROOT + "/expenses";
            String revenues = ROOT + "/revenues";
            rejects(client, member, "POST", expenses, EXPENSE, 403, "FORBIDDEN_FINANCE_ACCESS");
            rejects(client, outsider, "GET", expenses, null, 403, "FORBIDDEN_WORKSPACE_ACCESS");
            rejects(client, owner, "POST", expenses, EXPENSE.replace("\"100.2\"", "100.2"),
                    400, "INVALID_INPUT_VALUE");
            rejects(client, owner, "POST", expenses, EXPENSE.replace("501", "999"),
                    400, "INVALID_INPUT_VALUE");
            JsonNode created = call(client, owner, "POST", expenses, EXPENSE, 201).path("data");
            assertThat(created.path("amount").stringValue()).isEqualTo("100.20");
            assertThat(created.path("memo").stringValue()).isEqualTo("studio");
            String expense = expenses + "/" + created.path("expenseId").longValue();
            assertThat(call(client, owner, "PATCH", expense, version(EXPENSE, 0), 200)
                    .path("data").path("version").longValue()).isZero();
            assertThat(call(client, owner, "PATCH", expense, version(EXPENSE.replace("100.2", "100.21"), 0), 200)
                    .path("data").path("version").longValue()).isEqualTo(1);
            rejects(client, owner, "PATCH", expense, version(EXPENSE, 0), 409, "EXPENSE_VERSION_CONFLICT");

            JsonNode revenue = call(client, owner, "POST", revenues, REVENUE, 201).path("data");
            assertThat(revenue.path("revenueType").stringValue()).isEqualTo("SPONSORSHIP");
            assertThat(revenue.path("targetName").stringValue()).isEqualTo("Test Channel");
            String revenuePath = revenues + "/" + revenue.path("revenueId").longValue();
            rejects(client, owner, "POST", revenuePath + "/void", "{\"expectedVersion\":1}",
                    409, "REVENUE_VERSION_CONFLICT");
            assertThat(call(client, owner, "GET", revenues + "?projectId=501", null, 200)
                    .path("data").path("totalCount").intValue()).isZero();
            call(client, owner, "POST", revenuePath + "/void", "{\"expectedVersion\":0}", 200);

            jdbc.update("UPDATE video_projects SET deleted_at = CURRENT_TIMESTAMP WHERE project_id = 501");
            JsonNode list = call(client, owner, "GET", expenses
                    + "?projectId=501&startDate=2026-01-10&endDate=2026-01-10&page=9", null, 200).path("data");
            assertThat(list.path("page").intValue()).isEqualTo(1);
            assertThat(list.path("items").path(0).path("targetDeleted").booleanValue()).isTrue();
            assertThat(list.path("items").path(0).path("targetName").stringValue()).contains("First Project");
            rejects(client, owner, "PATCH", expense, version(EXPENSE, 1), 409, "INVALID_RESOURCE_STATE");
            assertThat(call(client, owner, "POST", expense + "/void", "{\"expectedVersion\":1}", 200)
                    .path("data").path("status").stringValue()).isEqualTo("VOIDED");
        }
    }

    @Test
    void competingLedgerEditsCommitExactlyOneChangeForEachEntryType() throws Exception {
        SessionGrant owner = session(101);
        try (HttpClient client = HttpClient.newHttpClient(); ExecutorService pool = Executors.newFixedThreadPool(2)) {
            verifyCompetingEdits(client, pool, owner, ROOT + "/expenses", "expenseId", "EXPENSE_VERSION_CONFLICT",
                    EXPENSE.replace("\"PROJECT\",\"projectId\":501", "\"WORKSPACE\""));
            verifyCompetingEdits(client, pool, owner, ROOT + "/revenues", "revenueId", "REVENUE_VERSION_CONFLICT",
                    REVENUE);
        }
    }

    @Test
    void movesExpenseToGroupWhileAnotherAdminAttachesItsOriginalProject() throws Exception {
        jdbc.update("""
                INSERT INTO workspace_members (workspace_id, user_id, workspace_role, status, joined_at, created_at)
                VALUES (201, 103, 'ADMIN', 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """);
        SessionGrant owner = session(101);
        SessionGrant admin = session(103);
        try (HttpClient client = HttpClient.newHttpClient(); ExecutorService pool = Executors.newSingleThreadExecutor()) {
            long projectId = call(client, owner, "POST", ROOT + "/projects", """
                    {"title":"Lock order project","channelId":401,"defaultVideoType":"LONG"}
                    """, 201).path("data").path("projectInfo").path("projectId").longValue();
            long groupId = call(client, owner, "POST", ROOT + "/project-groups", """
                    {"name":"Lock order group"}
                    """, 201).path("data").path("projectGroupId").longValue();
            long expenseId = call(client, admin, "POST", ROOT + "/expenses",
                    EXPENSE.replace("501", Long.toString(projectId)), 201).path("data").path("expenseId").longValue();
            String target = """
                    {"expectedVersion":0,"scopeType":"PROJECT_GROUP","projectGroupId":%d,
                     "expenseType":"STUDIO","amount":"100.2","occurredOn":"2026-01-10"}
                    """.formatted(groupId);

            TransactionTemplate attachment = new TransactionTemplate(transactions);
            attachment.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
            CountDownLatch lookingUpGroup = groupLockProbe.observeNextReadLock();
            Future<HttpResponse<String>> change;
            try {
                change = attachment.execute(status -> {
                    jdbc.queryForObject("SELECT project_group_id FROM project_groups WHERE project_group_id = ? FOR UPDATE",
                            Long.class, groupId);
                    Future<HttpResponse<String>> editing = pool.submit(
                            () -> send(client, admin, "PATCH", ROOT + "/expenses/" + expenseId, target));
                    assertThat(await(lookingUpGroup)).isTrue();
                    projectGroups.attach(101, 201, groupId, Map.of(projectId, 0L));
                    return editing;
                });
            } finally {
                groupLockProbe.disarm();
            }
            assertThat(change).isNotNull();
            HttpResponse<String> response = change.get(10, TimeUnit.SECONDS);
            assertThat(response.statusCode()).as("expense response: %s", response.body()).isEqualTo(200);
            JsonNode result = json.readTree(response.body()).path("data");
            assertThat(result.path("projectGroupId").longValue()).isEqualTo(groupId);
            assertThat(result.path("version").longValue()).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT project_group_id FROM video_projects WHERE project_id = ?",
                    Long.class, projectId)).isEqualTo(groupId);
        } finally {
            jdbc.update("""
                    UPDATE workspace_members SET status = 'REMOVED', left_at = CURRENT_TIMESTAMP
                    WHERE workspace_id = 201 AND user_id = 103
                    """);
        }
    }

    private static boolean await(CountDownLatch signal) {
        try {
            return signal.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private void verifyCompetingEdits(HttpClient client, ExecutorService pool, SessionGrant owner, String collection,
            String idField, String conflictCode, String body) throws Exception {
        long id = call(client, owner, "POST", collection, body, 201).path("data").path(idField).longValue();
        String path = collection + "/" + id;
        CountDownLatch release = new CountDownLatch(1);
        Callable<HttpResponse<String>> change = () -> {
            release.await(6, TimeUnit.SECONDS);
            return send(client, owner, "PATCH", path, version(body.replace("2026-01-10", "2026-01-11"), 0));
        };
        Future<HttpResponse<String>> first = pool.submit(change);
        Future<HttpResponse<String>> second = pool.submit(change);
        release.countDown();
        HttpResponse<String> left = first.get(10, TimeUnit.SECONDS);
        HttpResponse<String> right = second.get(10, TimeUnit.SECONDS);
        assertThat(new int[] {left.statusCode(), right.statusCode()}).containsExactlyInAnyOrder(200, 409);
        JsonNode accepted = json.readTree(left.statusCode() == 200 ? left.body() : right.body()).path("data");
        JsonNode conflict = json.readTree(left.statusCode() == 409 ? left.body() : right.body());
        assertThat(accepted.path("version").longValue()).isEqualTo(1);
        assertThat(conflict.path("errorCode").stringValue()).isEqualTo(conflictCode);
    }

    private String readAt(long id) {
        return jdbc.queryForObject("SELECT read_at FROM notifications WHERE notification_id = ?", String.class, id);
    }

    private static String cursor(JsonNode page) {
        JsonNode next = page.path("nextCursor");
        return "&beforeTimestamp=" + URLEncoder.encode(next.path("timestamp").stringValue(), StandardCharsets.UTF_8)
                + "&beforeNotificationId=" + next.path("notificationId").longValue();
    }

    private static String version(String body, long version) {
        return "{\"expectedVersion\":" + version + "," + body.substring(1);
    }

    private SessionGrant session(long userId) {
        return sessions.issue(issuances.prepare(InetAddress.getLoopbackAddress()),
                sessions.captureReplacement(null), userId, "EMAIL_PASSWORD");
    }

    private void rejects(HttpClient client, SessionGrant session, String method, String path, String body, int status,
            String error) throws Exception {
        assertThat(call(client, session, method, path, body, status).path("errorCode").stringValue()).isEqualTo(error);
    }

    private JsonNode call(HttpClient client, SessionGrant session, String method, String path, String body, int status)
            throws Exception {
        HttpResponse<String> response = send(client, session, method, path, body);
        assertThat(response.statusCode()).as("API response %s %s: %s", method, path, response.body()).isEqualTo(status);
        return json.readTree(response.body());
    }

    private HttpResponse<String> send(HttpClient client, SessionGrant session, String method, String path, String body)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(8)).header("Authorization", "Bearer " + session.accessToken());
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        return client.send(request.method(method,
                body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class LockInspectionConfiguration {
        @Bean
        GroupLockProbe groupLockProbe() {
            return new GroupLockProbe();
        }

        @Bean
        HibernatePropertiesCustomizer groupLockInspection(GroupLockProbe probe) {
            return properties -> properties.put("hibernate.session_factory.statement_inspector", probe);
        }
    }

    static final class GroupLockProbe implements StatementInspector {
        private final transient AtomicReference<CountDownLatch> pending = new AtomicReference<>();

        CountDownLatch observeNextReadLock() {
            CountDownLatch signal = new CountDownLatch(1);
            pending.set(signal);
            return signal;
        }

        void disarm() {
            pending.set(null);
        }

        @Override
        public String inspect(String sql) {
            String query = sql.toLowerCase(Locale.ROOT);
            if (query.contains(" from project_groups ") && query.contains(" for share")) {
                CountDownLatch signal = pending.getAndSet(null);
                if (signal != null) {
                    signal.countDown();
                }
            }
            return sql;
        }
    }
}
