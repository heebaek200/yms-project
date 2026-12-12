package com.yms.task.controller;

import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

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
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "yms.test.api=tasks")
@Import(MysqlTestConfiguration.class)
@Sql(scripts = "/db/fixtures/foundation.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@Sql(statements = """
        INSERT INTO user_policy_consents (user_id, policy_version, accepted_at)
        VALUES (101, 'test-v1', CURRENT_TIMESTAMP(3))
             , (102, 'test-v1', CURRENT_TIMESTAMP(3))
             , (103, 'test-v1', CURRENT_TIMESTAMP(3));
        """, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class TaskApiTest {
    private static final String TASKS = "/api/projects/501/tasks";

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
    void normalizedNoOpDoesNotAdvanceVersionAndReviewTransitionsRecordHistory() throws Exception {
        SessionGrant owner = session(101L);
        jdbc.update("UPDATE video_projects SET due_date = '2026-12-15' WHERE project_id = 501");
        try (HttpClient client = HttpClient.newHttpClient()) {
            JsonNode created = data(request(client, owner, "POST", TASKS, """
                    {"taskTypeId":701,"assigneeProjectMemberId":602,"content":"  Review cut  ",
                     "startDate":"2026-12-10","endDate":"2026-12-16","workerAmount":"3.5"}
                    """), 201);
            JsonNode task = created.path("task");
            long id = task.path("taskId").longValue();
            String endpoint = TASKS + "/" + id;
            assertThat(created.path("dueDateWarning").booleanValue()).isTrue();
            assertThat(created.path("projectDueDate").stringValue()).isEqualTo("2026-12-15");
            assertThat(task.path("workerAmount").stringValue()).isEqualTo("3.50");
            assertThat(task.path("version").longValue()).isZero();
            assertThat(task.path("canEdit").booleanValue()).isTrue();

            JsonNode noOp = data(request(client, owner, "PATCH", endpoint, """
                    {"content":" Review cut ","workerAmount":"3.50","expectedVersion":0}
                    """), 200);
            assertThat(noOp.path("task").path("version").longValue()).isZero();
            assertThat(data(request(client, owner, "GET", endpoint + "/histories", null), 200).size()).isOne();
            data(request(client, owner, "PATCH", endpoint, """
                    {"workerAmount":"4.25","expectedVersion":0}
                    """), 200);
            error(request(client, owner, "PATCH", endpoint, """
                    {"workerAmount":"4.25","expectedVersion":0}
                    """), 409, "TASK_VERSION_CONFLICT");
            error(request(client, owner, "PATCH", endpoint + "/status", """
                    {"status":"COMPLETED","expectedVersion":1}
                    """), 409, "INVALID_TASK_STATUS_TRANSITION");
            transition(client, owner, endpoint, "PROGRESS", 1);
            transition(client, owner, endpoint, "REVIEW", 2);
            error(request(client, owner, "PATCH", endpoint + "/status", """
                    {"status":"PROGRESS","expectedVersion":3}
                    """), 400, "INVALID_INPUT_VALUE");
            JsonNode rejected = data(request(client, owner, "PATCH", endpoint + "/status", """
                    {"status":"PROGRESS","rejectionReason":"  Add subtitles  ","expectedVersion":3}
                    """), 200);
            assertThat(rejected.path("task").path("latestRejectionReason").stringValue())
                    .isEqualTo("Add subtitles");
            JsonNode histories = data(request(client, owner, "GET", endpoint + "/histories", null), 200);
            assertThat(histories.path(0).path("eventType").stringValue()).isEqualTo("REJECTED");
            assertThat(histories.path(3).path("changedFields").path(0).path("previousValue").stringValue())
                    .isEqualTo("3.50");

            transition(client, owner, endpoint, "REVIEW", 4);
            JsonNode completed = transition(client, owner, endpoint, "COMPLETED", 5);
            assertThat(completed.path("task").path("completedAt").isString()).isTrue();
            assertThat(completed.path("suggestProjectUpload").booleanValue()).isTrue();
            JsonNode cancelled = transition(client, owner, endpoint, "REVIEW", 6);
            assertThat(cancelled.path("task").path("completedAt").isNull()).isTrue();
            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM notifications
                    WHERE project_task_id = ? AND user_id = 102 AND notification_type = 'TASK_UPDATE'
                    """, Integer.class, id)).isEqualTo(3);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notifications WHERE project_task_id = ? AND user_id = 101",
                    Integer.class, id)).isZero();
        }
    }

    @Test
    void anchorResetsOnlySearchFiltersAndViewerSeesAmountsOnlyForOwnTasks() throws Exception {
        SessionGrant owner = session(101L);
        SessionGrant viewer = session(102L);
        SessionGrant outsider = session(103L);
        jdbc.update("UPDATE project_members SET permission_level = 'VIEW' WHERE project_member_id = 602");
        jdbc.update("UPDATE project_tasks SET assignee_project_member_id = 601 WHERE project_task_id = 801");
        try (HttpClient client = HttpClient.newHttpClient()) {
            JsonNode page = data(request(client, viewer, "GET", TASKS + "?keyword=no-match&anchorTaskId=801&size=1",
                    null), 200);
            assertThat(page.path("anchorMatched").booleanValue()).isTrue();
            assertThat(page.path("filtersOverridden").booleanValue()).isTrue();
            assertThat(page.path("items").path(0).path("taskId").longValue()).isEqualTo(801L);
            assertThat(page.path("items").path(0).has("workerAmount")).isFalse();
            assertThat(data(request(client, viewer, "GET", TASKS + "/802", null), 200)
                    .path("workerAmount").stringValue()).isEqualTo("200.75");
            error(request(client, outsider, "GET", TASKS + "/801", null), 404, "TASK_NOT_FOUND");
            error(request(client, outsider, "GET", TASKS, null), 403, "FORBIDDEN_PROJECT_ACCESS");
            error(request(client, viewer, "DELETE", TASKS + "/801", """
                    {"expectedVersion":0}
                    """), 403, "INSUFFICIENT_PROJECT_PERMISSIONS");

            JsonNode deleted = data(request(client, owner, "DELETE", TASKS + "/801", """
                    {"expectedVersion":0}
                    """), 200);
            assertThat(deleted.path("canRestore").booleanValue()).isTrue();
            JsonNode notInScope = data(request(client, viewer, "GET", TASKS + "?anchorTaskId=801", null), 200);
            assertThat(notInScope.path("anchorMatched").booleanValue()).isFalse();
            JsonNode deletedPage = data(request(client, viewer, "GET", TASKS + "?anchorTaskId=801&deletedState=DELETED",
                    null), 200);
            assertThat(deletedPage.path("anchorMatched").booleanValue()).isTrue();
            JsonNode restored = data(request(client, owner, "POST", TASKS + "/801/restore", """
                    {"expectedVersion":1}
                    """), 200);
            assertThat(restored.path("deletedAt").isNull()).isTrue();
            assertThat(restored.path("version").longValue()).isEqualTo(2);
        } finally {
            jdbc.update("UPDATE project_members SET permission_level = 'EDIT' WHERE project_member_id = 602");
        }
    }

    @Test
    void confirmedSettlementProtectsTaskAndArchivedProjectsRemainReadOnly() throws Exception {
        SessionGrant owner = session(101L);
        jdbc.update("""
                INSERT INTO settlements (
                    settlement_id, workspace_id, worker_member_id, period_start, period_end, status, total_amount,
                    created_by_member_id, created_at, confirmed_by_member_id, confirmed_at
                ) VALUES (9001, 201, 302, '2026-01-01', '2026-01-31', 'CONFIRMED', 200.75, 301, CURRENT_TIMESTAMP,
                         301, CURRENT_TIMESTAMP)
                """);
        jdbc.update("""
                INSERT INTO settlement_items (settlement_id, project_task_id, amount_snapshot, completed_at_snapshot)
                VALUES (9001, 802, 200.75, '2026-01-12 03:00:00')
                """);
        try (HttpClient client = HttpClient.newHttpClient()) {
            JsonNode settled = data(request(client, owner, "GET", TASKS + "/802", null), 200);
            assertThat(settled.path("settled").booleanValue()).isTrue();
            assertThat(settled.path("canDelete").booleanValue()).isFalse();
            error(request(client, owner, "DELETE", TASKS + "/802", """
                    {"expectedVersion":0}
                    """), 409, "TASK_ALREADY_SETTLED");
            jdbc.update("""
                    UPDATE video_projects
                    SET archived_by_member_id = 301, archived_at = CURRENT_TIMESTAMP, status = 'UPLOADED'
                    WHERE project_id = 501
                    """);
            JsonNode archived = data(request(client, owner, "GET", TASKS + "/801", null), 200);
            assertThat(archived.path("canDelete").booleanValue()).isFalse();
            error(request(client, owner, "POST", TASKS, """
                    {"taskTypeId":701,"assigneeProjectMemberId":602,"workerAmount":"0"}
                    """), 409, "INVALID_RESOURCE_STATE");
        } finally {
            jdbc.update("""
                    UPDATE video_projects SET archived_by_member_id = NULL, archived_at = NULL, status = 'EDITING'
                    WHERE project_id = 501
                    """);
        }
    }

    @Test
    void mutationHidesTaskExistenceUntilProjectWriteAccessIsVerified() throws Exception {
        SessionGrant outsider = session(103L);
        SessionGrant owner = session(101L);
        String version = "{\"expectedVersion\":0}";
        try (HttpClient client = HttpClient.newHttpClient()) {
            error(request(client, outsider, "DELETE", TASKS + "/801", version), 403, "FORBIDDEN_PROJECT_ACCESS");
            error(request(client, outsider, "DELETE", TASKS + "/99999", version), 403, "FORBIDDEN_PROJECT_ACCESS");
            error(request(client, owner, "DELETE", TASKS + "/99999", version), 404, "TASK_NOT_FOUND");
        }
    }

    private JsonNode transition(HttpClient client, SessionGrant session, String endpoint, String state, int version)
            throws Exception {
        return data(request(client, session, "PATCH", endpoint + "/status",
                "{\"status\":\"" + state + "\",\"expectedVersion\":" + version + "}"), 200);
    }

    private SessionGrant session(long userId) throws Exception {
        String issuance = issuances.prepare(InetAddress.getByName("192.0.2.59"));
        return sessions.issue(issuance, sessions.captureReplacement(null), userId, "EMAIL_PASSWORD");
    }

    private HttpResponse<String> request(HttpClient client, SessionGrant session, String method, String path, String body)
            throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(8)).header("Authorization", "Bearer " + session.accessToken());
        if (body != null) {
            builder.header("Content-Type", "application/json");
        }
        return client.send(builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode data(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        return json.readTree(response.body()).path("data");
    }

    private void error(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(json.readTree(response.body()).path("errorCode").stringValue()).isEqualTo(code);
    }
}
