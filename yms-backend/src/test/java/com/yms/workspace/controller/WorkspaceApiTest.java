package com.yms.workspace.controller;

import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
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
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "yms.test.api=workspace-members")
@Import(MysqlTestConfiguration.class)
@Sql(scripts = "/db/fixtures/foundation.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WorkspaceApiTest {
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
    private SessionGrant outsider;

    @BeforeAll
    void openSessions() throws Exception {
        owner = grant(101L);
        worker = grant(102L);
        outsider = grant(103L);
    }

    @Test
    void createsWorkspaceWithDefaultsAndEnforcesReadAndPatchScope() throws Exception {
        try (HttpClient http = HttpClient.newHttpClient()) {
            JsonNode created = data(send(http, owner, "POST", "/api/workspaces",
                    "{\"name\":\"  New team  \",\"description\":\"  Team description \"}"), 201);
            long id = created.path("workspaceId").longValue();
            assertThat(created.path("name").stringValue()).isEqualTo("New team");
            assertThat(created.path("myRole").stringValue()).isEqualTo("OWNER");
            assertThat(created.path("activeProjectCount").longValue()).isZero();
            assertThat(jdbc.queryForList("SELECT name FROM task_types WHERE workspace_id = ?", String.class, id))
                    .containsExactlyInAnyOrder("가편집", "종합 편집", "자막", "썸네일");

            String path = "/api/workspaces/" + id;
            assertThat(data(send(http, owner, "GET", path, null), 200).path("description").stringValue())
                    .isEqualTo("Team description");
            JsonNode changed = data(send(http, owner, "PATCH", path, "{\"description\":null}"), 200);
            assertThat(changed.path("description").isNull()).isTrue();
            assertThat(changed.path("name").stringValue()).isEqualTo("New team");
            error(send(http, owner, "PATCH", path, "{\"name\":null}"), 400, "INVALID_INPUT_VALUE");
            error(send(http, outsider, "GET", path, null), 403, "FORBIDDEN_WORKSPACE_ACCESS");
            error(send(http, worker, "PATCH", "/api/workspaces/201", "{\"name\":\"Denied\"}"), 403,
                    "FORBIDDEN_WORKSPACE_ADMIN");
            JsonNode workspaces = data(send(http, owner, "GET", "/api/workspaces", null), 200);
            assertThat(workspaces.path(0).path("workspaceId").longValue()).isEqualTo(201L);
            assertThat(workspaces.path(0).path("activeProjectCount").longValue()).isEqualTo(1L);
        }
    }

    @Test
    void combinesMemberFiltersAndClampsThePageWithoutLeakingMemberships() throws Exception {
        String path = "/api/workspaces/201/members";
        try (HttpClient http = HttpClient.newHttpClient()) {
            JsonNode matched = data(send(http, owner, "GET", path
                    + "?keyword=WORKER&professionalRole=EDITOR&workspaceRole=MEMBER&page=77&size=1", null), 200);
            assertThat(matched.path("totalCount").longValue()).isEqualTo(1L);
            assertThat(matched.path("page").longValue()).isEqualTo(1L);
            assertThat(matched.path("size").intValue()).isEqualTo(1);
            JsonNode item = matched.path("items").path(0);
            assertThat(item.path("workspaceMemberId").longValue()).isEqualTo(302L);
            assertThat(item.path("professionalRoles").path(0).stringValue()).isEqualTo("EDITOR");
            assertThat(item.path("leftAt").isNull()).isTrue();
            assertThat(item.path("ownedProjectCount").longValue()).isZero();
            JsonNode empty = data(send(http, owner, "GET", path + "?workspaceMemberId=99999&page=2", null), 200);
            assertThat(empty.path("items").isEmpty()).isTrue();
            assertThat(empty.path("page").longValue()).isEqualTo(1L);
            error(send(http, owner, "GET", path + "?status=UNKNOWN", null), 400, "INVALID_FILTER_OPTION");
            error(send(http, worker, "GET", path, null), 403, "FORBIDDEN_WORKSPACE_ADMIN");
            error(send(http, outsider, "GET", path, null), 403, "FORBIDDEN_WORKSPACE_ACCESS");
        }
    }

    @Test
    void departureProtectsOwnersAndRetainsTaskReferencesAndParticipationHistory() throws Exception {
        jdbc.update("INSERT INTO users (user_id, email, name, created_at) VALUES (104, 'depart@example.test', 'Depart', CURRENT_TIMESTAMP)");
        jdbc.update("""
                INSERT INTO workspace_members (workspace_member_id, workspace_id, user_id, workspace_role, status,
                    joined_at, created_at) VALUES (87404, 201, 104, 'MEMBER', 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """);
        jdbc.update("""
                INSERT INTO project_members (project_member_id, project_id, workspace_member_id, permission_level,
                    is_active, joined_at) VALUES (87604, 501, 87404, 'EDIT', TRUE, CURRENT_TIMESTAMP)
                """);
        jdbc.update("""
                INSERT INTO project_tasks (project_task_id, project_id, task_type_id, content, assignee_project_member_id,
                    worker_amount, status, created_by_member_id, created_at)
                VALUES (87804, 501, 701, 'Open assignment', 87604, 0.00, 'WAITING', 301, CURRENT_TIMESTAMP)
                """);
        SessionGrant leaving = grant(104L);
        try (HttpClient http = HttpClient.newHttpClient()) {
            String path = "/api/workspaces/201/members";
            JsonNode ownerImpact = data(send(http, owner, "GET", path + "/301/departure-impact", null), 200);
            assertThat(ownerImpact.path("isLastActiveOwner").booleanValue()).isTrue();
            assertThat(ownerImpact.path("ownedProjects").path(0).path("projectId").longValue()).isEqualTo(501L);
            error(send(http, owner, "DELETE", path + "/me", null), 409, "LAST_OWNER_REQUIRED");

            JsonNode impact = data(send(http, leaving, "GET", path + "/87404/departure-impact", null), 200);
            assertThat(impact.path("activeProjectParticipationCount").longValue()).isEqualTo(1L);
            assertThat(impact.path("incompleteAssignedTaskCount").longValue()).isEqualTo(1L);
            error(send(http, leaving, "GET", path + "/302/departure-impact", null), 403,
                    "FORBIDDEN_WORKSPACE_MEMBER_MANAGEMENT");
            JsonNode left = data(send(http, leaving, "DELETE", path + "/me", null), 200);
            assertThat(left.path("status").stringValue()).isEqualTo("LEFT");
            assertThat(left.path("leftAt").isString()).isTrue();
            error(send(http, leaving, "GET", "/api/workspaces/201", null), 403, "FORBIDDEN_WORKSPACE_ACCESS");
            assertThat(jdbc.queryForObject("SELECT is_active FROM project_members WHERE project_member_id = 87604",
                    Boolean.class)).isFalse();
            assertThat(jdbc.queryForObject("""
                    SELECT event_type FROM project_member_histories WHERE project_member_id = 87604
                      AND change_source = 'WORKSPACE_MEMBERSHIP'
                    """, String.class)).isEqualTo("LEFT");
            assertThat(jdbc.queryForObject("SELECT assignee_project_member_id FROM project_tasks WHERE project_task_id = 87804",
                    Long.class)).isEqualTo(87604L);
        }
    }

    @Test
    void concurrentSelfDemotionsCannotLeaveAWorkspaceWithoutAnOwner() throws Exception {
        try (HttpClient http = HttpClient.newHttpClient()) {
            long id = data(send(http, owner, "POST", "/api/workspaces", "{\"name\":\"Concurrent\"}"), 201)
                    .path("workspaceId").longValue();
            jdbc.update("""
                    INSERT INTO workspace_members (workspace_id, user_id, workspace_role, status, joined_at, created_at)
                    VALUES (?, 102, 'OWNER', 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                    """, id);
            long first = memberId(id, 101L);
            long second = memberId(id, 102L);
            String path = "/api/workspaces/" + id + "/members/";
            CompletableFuture<HttpResponse<String>> a = http.sendAsync(request(owner, "PATCH", path + first,
                    "{\"workspaceRole\":\"MEMBER\"}"), HttpResponse.BodyHandlers.ofString());
            CompletableFuture<HttpResponse<String>> b = http.sendAsync(request(worker, "PATCH", path + second,
                    "{\"workspaceRole\":\"MEMBER\"}"), HttpResponse.BodyHandlers.ofString());
            List<HttpResponse<String>> results = List.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS));
            assertThat(results.stream().map(HttpResponse::statusCode)).containsExactlyInAnyOrder(200, 409);
            error(results.stream().filter(response -> response.statusCode() == 409).findFirst().orElseThrow(),
                    409, "LAST_OWNER_REQUIRED");
            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM workspace_members WHERE workspace_id = ? AND workspace_role = 'OWNER'
                      AND status = 'ACTIVE'
                    """, Long.class, id)).isEqualTo(1L);
        }
    }

    private long memberId(long workspaceId, long userId) {
        return jdbc.queryForObject("SELECT workspace_member_id FROM workspace_members WHERE workspace_id = ? AND user_id = ?",
                Long.class, workspaceId, userId);
    }

    private SessionGrant grant(long userId) throws Exception {
        jdbc.update("INSERT INTO user_policy_consents (user_id, policy_version, accepted_at) VALUES (?, 'test-v1', CURRENT_TIMESTAMP(3))",
                userId);
        return sessions.issue(issuances.prepare(InetAddress.getByName("192.0.2.64")),
                sessions.captureReplacement(null), userId, "EMAIL_PASSWORD");
    }

    private HttpResponse<String> send(HttpClient http, SessionGrant grant, String method, String path, String body)
            throws Exception {
        return http.send(request(grant, method, path, body), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest request(SessionGrant grant, String method, String path, String body) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(8)).header("Authorization", "Bearer " + grant.accessToken());
        return body == null ? builder.method(method, HttpRequest.BodyPublishers.noBody()).build()
                : builder.header("Content-Type", "application/json")
                        .method(method, HttpRequest.BodyPublishers.ofString(body)).build();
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
