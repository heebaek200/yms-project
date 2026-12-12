package com.yms.settlement.controller;

import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.yms.auth.service.SessionGrant;
import com.yms.auth.service.SessionIssuanceService;
import com.yms.auth.service.SessionService;
import com.yms.support.MysqlTestConfiguration;
import org.junit.jupiter.api.Test;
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
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "yms.test.api=settlements")
@Import(MysqlTestConfiguration.class)
@Sql(scripts = "/db/fixtures/foundation.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@Sql(statements = """
        INSERT INTO user_policy_consents (user_id, policy_version, accepted_at)
        VALUES (101, 'test-v1', CURRENT_TIMESTAMP(3))
             , (102, 'test-v1', CURRENT_TIMESTAMP(3));
        """, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class SettlementApiTest {
    private static final String ADMIN = "/api/workspaces/201/settlements";
    private static final String CANDIDATES = "/api/workspaces/201/settlement-candidates";
    private static final String MINE = "/api/users/me/settlements";
    private static final String JANUARY = "?periodStart=2026-01-01&periodEnd=2026-01-31";
    private static final String MARCH = "?periodStart=2026-03-01&periodEnd=2026-03-31";
    private static final String APRIL_FIRST = "?periodStart=2026-04-01&periodEnd=2026-04-01";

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

    @Test
    void draftDriftRequiresRecalculationAndPaidItemsKeepTheConfirmedSnapshot() throws Exception {
        SessionGrant owner = session(101L);
        SessionGrant worker = session(102L);
        try (HttpClient client = HttpClient.newHttpClient()) {
            JsonNode candidates = data(request(client, owner, "GET", CANDIDATES + JANUARY, null), 200);
            assertThat(candidates.path(0).path("workerMemberId").longValue()).isEqualTo(302);
            assertThat(candidates.path(0).path("totalAmount").stringValue()).isEqualTo("301.00");
            error(request(client, owner, "GET", CANDIDATES + "?periodStart=2026-02-29&periodEnd=2026-03-01",
                    null), 400, "INVALID_SETTLEMENT_PERIOD");
            error(request(client, worker, "GET", ADMIN, null), 403, "FORBIDDEN_FINANCE_ACCESS");

            JsonNode draft = create(client, owner, "01");
            long id = draft.path("settlementId").longValue();
            String endpoint = ADMIN + "/" + id;
            assertThat(draft.path("version").intValue()).isOne();
            assertThat(draft.path("settlementItems").size()).isEqualTo(2);
            assertThat(draft.path("confirmedAt").isNull()).isTrue();
            assertThat(data(request(client, owner, "GET", CANDIDATES + JANUARY, null), 200).size()).isZero();
            error(request(client, owner, "GET", MINE + "?workspaceId=201", null), 403, "FORBIDDEN_FINANCE_ACCESS");
            JsonNode mine = data(request(client, worker, "GET", MINE
                    + "?workspaceId=201&periodEnd=2026-01-01&status=DRAFT&page=999", null), 200);
            assertThat(mine.path("page").intValue()).isOne();
            assertThat(mine.path("items").path(0).path("settlementId").longValue()).isEqualTo(id);
            assertThat(mine.path("items").path(0).path("taskCount").intValue()).isEqualTo(2);
            assertThat(mine.path("items").path(0).has("workerMemberId")).isFalse();
            assertThat(data(request(client, worker, "GET", MINE + "?workspaceId=201&page=0", null), 200)
                    .path("page").intValue()).isOne();

            jdbc.update("UPDATE project_tasks SET worker_amount = 110.00 WHERE project_task_id = 801");
            error(request(client, owner, "POST", endpoint + "/confirm", version(1)), 409,
                    "SETTLEMENT_RECALCULATION_REQUIRED");
            JsonNode changed = data(request(client, owner, "POST", endpoint + "/recalculate", version(1)), 200);
            assertThat(changed.path("amountChanges").path(0).path("previousAmount").stringValue()).isEqualTo("100.25");
            assertThat(changed.path("amountChanges").path(0).path("currentAmount").stringValue()).isEqualTo("110.00");
            assertThat(changed.path("settlement").path("totalAmount").stringValue()).isEqualTo("310.75");
            assertThat(changed.path("settlement").path("version").intValue()).isEqualTo(2);
            error(request(client, owner, "POST", endpoint + "/recalculate", version(1)), 409,
                    "SETTLEMENT_VERSION_CONFLICT");
            JsonNode unchanged = data(request(client, owner, "POST", endpoint + "/recalculate", version(2)), 200);
            assertThat(unchanged.path("settlement").path("version").intValue()).isEqualTo(3);
            assertThat(unchanged.path("amountChanges").size()).isZero();
            JsonNode confirmed = data(request(client, owner, "POST", endpoint + "/confirm", version(3)), 200);
            assertThat(confirmed.path("status").stringValue()).isEqualTo("CONFIRMED");
            assertThat(confirmed.path("version").intValue()).isEqualTo(4);

            jdbc.update("""
                    UPDATE video_projects
                       SET title = 'Renamed'
                         , deleted_at = CURRENT_TIMESTAMP
                         , deleted_by_member_id = 301
                     WHERE project_id = 501
                    """);
            JsonNode paid = data(request(client, owner, "POST", endpoint + "/mark-paid", version(4)), 200);
            assertThat(paid.path("status").stringValue()).isEqualTo("PAID");
            assertThat(paid.path("version").intValue()).isEqualTo(5);
            assertThat(paid.path("settlementItems").path(0).path("projectTitle").stringValue())
                    .isEqualTo("First Project");
            assertThat(paid.path("settlementItems").path(0).path("projectDeleted").booleanValue()).isTrue();
            JsonNode ownDetail = data(request(client, worker, "GET", MINE + "/" + id + "?workspaceId=201", null), 200);
            assertThat(ownDetail.path("totalAmount").stringValue()).isEqualTo("310.75");
            assertThat(ownDetail.path("settlementItems").path(0).path("amountSnapshot").stringValue())
                    .isEqualTo("110.00");
            error(request(client, owner, "DELETE", endpoint, version(5)), 409, "SETTLEMENT_NOT_DRAFT");
            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM notifications
                     WHERE settlement_id = ?
                       AND user_id = 102
                       AND notification_type = 'SETTLEMENT_UPDATE'
                    """, Integer.class, id)).isEqualTo(2);
        } finally {
            jdbc.update("UPDATE project_tasks SET worker_amount = 100.25 WHERE project_task_id = 801");
            jdbc.update("""
                    UPDATE video_projects
                       SET title = 'First Project'
                         , deleted_at = NULL
                         , deleted_by_member_id = NULL
                     WHERE project_id = 501
                    """);
        }
    }

    @Test
    void overflowPreservesAnExistingDraftAndNeverCreatesAReservation() throws Exception {
        SessionGrant owner = session(101L);
        jdbc.update("""
                INSERT INTO project_tasks (
                    project_task_id
                  , project_id
                  , task_type_id
                  , assignee_project_member_id
                  , worker_amount
                  , status
                  , completed_at
                  , created_by_member_id
                  , created_at
                )
                VALUES (1801, 501, 701, 602, 10.00, 'COMPLETED', '2026-03-01 03:00:00', 301, '2026-03-01')
                     , (1802, 501, 701, 602, 20.00, 'COMPLETED', '2026-03-02 03:00:00', 301, '2026-03-01')
                """);
        try (HttpClient client = HttpClient.newHttpClient()) {
            JsonNode draft = create(client, owner, "03");
            String endpoint = ADMIN + "/" + draft.path("settlementId").longValue();
            jdbc.update("UPDATE project_tasks SET worker_amount = 9999999999999.99 WHERE project_task_id = 1801");
            jdbc.update("UPDATE project_tasks SET worker_amount = 0.01 WHERE project_task_id = 1802");
            String message = "정산 합계가 허용 범위를 초과합니다. 정산 기간을 나눠 주세요.";
            JsonNode recalc = error(request(client, owner, "POST", endpoint + "/recalculate", version(1)), 400,
                    "INVALID_INPUT_VALUE");
            assertThat(recalc.path("message").stringValue()).isEqualTo(message);
            JsonNode unchanged = data(request(client, owner, "GET", endpoint, null), 200);
            assertThat(unchanged.path("version").intValue()).isOne();
            assertThat(unchanged.path("totalAmount").stringValue()).isEqualTo("30.00");
            assertThat(unchanged.path("settlementItems").path(0).path("amountSnapshot").stringValue())
                    .isEqualTo("10.00");
            assertThat(data(request(client, owner, "GET", CANDIDATES + MARCH, null), 200).size()).isZero();

            data(request(client, owner, "DELETE", endpoint, version(1)), 200);
            JsonNode candidates = data(request(client, owner, "GET", CANDIDATES + MARCH, null), 200);
            assertThat(candidates.path(0).path("totalAmount").stringValue()).isEqualTo("10000000000000.00");
            JsonNode rejected = error(request(client, owner, "POST", ADMIN, createBody("03")), 400,
                    "INVALID_INPUT_VALUE");
            assertThat(rejected.path("message").stringValue()).isEqualTo(message);
            assertThat(data(request(client, owner, "GET", ADMIN + MARCH, null), 200)
                    .path("totalCount").longValue()).isZero();
            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM settlement_items WHERE project_task_id IN (1801, 1802)
                    """, Integer.class)).isZero();
            jdbc.update("UPDATE project_tasks SET worker_amount = 9999999999999.98 WHERE project_task_id = 1801");
            assertThat(create(client, owner, "03").path("totalAmount").stringValue()).isEqualTo("9999999999999.99");
        }
    }

    @Test
    void seoulMidnightAndConcurrentTaskChangesPreserveExactlyOneReservedSnapshot() throws Exception {
        SessionGrant owner = session(101L);
        SessionGrant worker = session(102L);
        jdbc.update("""
                INSERT INTO project_tasks (
                    project_task_id
                  , project_id
                  , task_type_id
                  , assignee_project_member_id
                  , worker_amount
                  , status
                  , completed_at
                  , created_by_member_id
                  , created_at
                )
                VALUES (1851, 501, 701, 602, 7.00, 'COMPLETED', '2026-03-31 15:00:00', 301, '2026-03-30')
                     , (1852, 501, 701, 602, 8.00, 'COMPLETED', '2026-04-01 15:00:00', 301, '2026-03-30')
                """);
        String body = """
                {"workerMemberId":302,"periodStart":"2026-04-01","periodEnd":"2026-04-01"}
                """;
        try (HttpClient client = HttpClient.newHttpClient()) {
            JsonNode candidates = data(request(client, owner, "GET", CANDIDATES + APRIL_FIRST, null), 200);
            assertThat(candidates.path(0).path("totalAmount").stringValue()).isEqualTo("7.00");
            CompletableFuture<HttpResponse<String>> firstCreate = client.sendAsync(http(owner, "POST", ADMIN, body),
                    HttpResponse.BodyHandlers.ofString());
            CompletableFuture<HttpResponse<String>> secondCreate = client.sendAsync(http(owner, "POST", ADMIN, body),
                    HttpResponse.BodyHandlers.ofString());
            HttpResponse<String> first = firstCreate.get(10, TimeUnit.SECONDS);
            HttpResponse<String> second = secondCreate.get(10, TimeUnit.SECONDS);
            boolean firstCreated = first.statusCode() == 201;
            long id = data(firstCreated ? first : second, 201).path("settlementId").longValue();
            error(firstCreated ? second : first, 409, "SETTLEMENT_NO_PAYABLE_TASKS");

            String endpoint = ADMIN + "/" + id;
            CompletableFuture<HttpResponse<String>> confirm = client.sendAsync(
                    http(owner, "POST", endpoint + "/confirm", version(1)), HttpResponse.BodyHandlers.ofString());
            CompletableFuture<HttpResponse<String>> cancelCompletion = client.sendAsync(
                    http(worker, "PATCH", "/api/projects/501/tasks/1851/status",
                            """
                            {"status":"REVIEW","expectedVersion":0}
                            """),
                    HttpResponse.BodyHandlers.ofString());
            HttpResponse<String> confirmation = confirm.get(10, TimeUnit.SECONDS);
            HttpResponse<String> cancellation = cancelCompletion.get(10, TimeUnit.SECONDS);
            if (confirmation.statusCode() == 200) {
                error(cancellation, 409, "TASK_ALREADY_SETTLED");
                assertThat(data(confirmation, 200).path("totalAmount").stringValue()).isEqualTo("7.00");
            } else {
                error(confirmation, 409, "SETTLEMENT_RECALCULATION_REQUIRED");
                data(cancellation, 200);
                assertThat(data(request(client, owner, "GET", endpoint, null), 200).path("version").intValue())
                        .isOne();
            }
            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM settlement_items WHERE project_task_id IN (1851, 1852)
                    """, Integer.class)).isOne();
        }
    }

    private JsonNode create(HttpClient client, SessionGrant owner, String month) throws Exception {
        return data(request(client, owner, "POST", ADMIN, createBody(month)), 201);
    }

    private static String createBody(String month) {
        return """
                {"workerMemberId":302,"periodStart":"2026-%s-01","periodEnd":"2026-%s-31"}
                """.formatted(month, month);
    }

    private static String version(int version) {
        return "{\"expectedVersion\":" + version + "}";
    }

    private SessionGrant session(long userId) throws Exception {
        String issuance = issuances.prepare(InetAddress.getByName("192.0.2.68"));
        return sessions.issue(issuance, sessions.captureReplacement(null), userId, "EMAIL_PASSWORD");
    }

    private HttpResponse<String> request(HttpClient client, SessionGrant session, String method, String path, String body)
            throws Exception {
        return client.send(http(session, method, path, body), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest http(SessionGrant session, String method, String path, String body) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(8)).header("Authorization", "Bearer " + session.accessToken());
        if (body != null) {
            builder.header("Content-Type", "application/json");
        }
        return builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private JsonNode data(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        return json.readTree(response.body()).path("data");
    }

    private JsonNode error(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        JsonNode error = json.readTree(response.body());
        assertThat(error.path("errorCode").stringValue()).isEqualTo(code);
        return error;
    }
}
