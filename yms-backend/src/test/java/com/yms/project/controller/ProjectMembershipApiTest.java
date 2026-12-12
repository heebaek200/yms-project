package com.yms.project.controller;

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
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "yms.test.api=project-members")
@Import(MysqlTestConfiguration.class)
@Sql(scripts = "/db/fixtures/foundation.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ProjectMembershipApiTest {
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
    void openSessionsAndUpgradeExistingData() throws Exception {
        ResourceDatabasePopulator backfill = new ResourceDatabasePopulator(
                new ClassPathResource("db/migration/V3__baseline_existing_project_members.sql"));
        backfill.execute(jdbc.getDataSource());
        backfill.execute(jdbc.getDataSource());
        owner = grant(101L);
        worker = grant(102L);
        outsider = grant(103L);
    }

    @Test
    void filtersMembersAndProvidesExistingAuditHistoryOnlyToManagers() throws Exception {
        String base = "/api/projects/501/members";
        try (HttpClient http = HttpClient.newHttpClient()) {
            JsonNode data = data(send(http, worker, "GET", base + "?active=true&permissionLevel=EDIT", null), 200);
            assertThat(data.path("canManage").booleanValue()).isFalse();
            assertThat(data.path("activeMembers").path(0).path("projectMemberId").longValue()).isEqualTo(601L);
            assertThat(data.path("activeMembers").path(0).path("isOwner").booleanValue()).isTrue();
            assertThat(data.path("inactiveMembers").isEmpty()).isTrue();
            error(send(http, worker, "GET", base + "/601/histories", null), 403, "INSUFFICIENT_PROJECT_PERMISSIONS");
            error(send(http, outsider, "GET", base, null), 404, "PROJECT_NOT_FOUND");
            error(send(http, owner, "GET", base + "?active=malformed", null), 400, "INVALID_INPUT_VALUE");
            JsonNode history = data(send(http, owner, "GET", base + "/601/histories", null), 200);
            assertThat(history.size()).isEqualTo(1);
            assertThat(history.path(0).path("eventType").stringValue()).isEqualTo("BASELINE");
            assertThat(history.path(0).path("changedByName").stringValue()).isEqualTo("SYSTEM");
        }
    }

    @Test
    void rejectsAnEntireIneligibleBatchAndPreservesReadPositionAndAssignmentsOnRejoin() throws Exception {
        jdbc.update("INSERT INTO users (user_id, email, name, created_at) VALUES (104, 'new-participant@example.test', 'Fresh', CURRENT_TIMESTAMP)");
        jdbc.update("""
                INSERT INTO workspace_members (workspace_member_id, workspace_id, user_id, workspace_role, status,
                    joined_at, created_at) VALUES (88204, 201, 104, 'MEMBER', 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """);
        jdbc.update("""
                INSERT INTO chat_messages (chat_message_id, project_id, sender_project_member_id, client_message_id,
                    message, sent_at)
                VALUES (88401, 501, 601, '739d06bc-46aa-4018-92e5-d071167aadfe', 'Stored chat', CURRENT_TIMESTAMP)
                """);
        String base = "/api/projects/501/members";
        try (HttpClient http = HttpClient.newHttpClient()) {
            JsonNode candidates = data(send(http, owner, "GET", "/api/projects/501/member-candidates", null), 200);
            assertThat(candidates.path(0).path("workspaceMemberId").longValue()).isEqualTo(88204L);
            assertThat(candidates.path(0).path("projectMemberId").isNull()).isTrue();

            HttpResponse<String> invalid = send(http, owner, "POST", base,
                    "{\"workspaceMemberIds\":[88204,999999],\"permissionLevel\":\"EDIT\"}");
            error(invalid, 409, "PROJECT_MEMBER_STATE_CHANGED");
            assertThat(json.readTree(invalid.body()).path("errors").path(0).path("value").stringValue())
                    .isEqualTo("999999");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM project_members WHERE workspace_member_id = 88204",
                    Long.class)).isZero();

            String add = "{\"workspaceMemberIds\":[88204],\"permissionLevel\":\"EDIT\"}";
            JsonNode first = data(send(http, owner, "POST", base, add), 201);
            assertThat(first.path("activeMembers").size()).isEqualTo(3);
            assertThat(first.path("restoredIncompleteTaskCount").longValue()).isZero();
            long memberId = jdbc.queryForObject("SELECT project_member_id FROM project_members WHERE workspace_member_id = 88204",
                    Long.class);
            assertThat(readPosition(memberId)).isEqualTo(88401L);
            jdbc.update("""
                    INSERT INTO project_tasks (project_task_id, project_id, task_type_id, content,
                        assignee_project_member_id, worker_amount, status, created_by_member_id, created_at)
                    VALUES (88504, 501, 701, 'Retained assignment', ?, 0.00, 'WAITING', 301, CURRENT_TIMESTAMP)
                    """, memberId);
            error(send(http, owner, "PATCH", base + "/601", "{\"permissionLevel\":\"VIEW\"}"), 409,
                    "PROJECT_OWNER_CANNOT_BE_REMOVED");
            JsonNode removed = data(send(http, owner, "DELETE", base + "/" + memberId, null), 200);
            assertThat(removed.path("inactiveMembers").path(0).path("projectMemberId").longValue()).isEqualTo(memberId);
            assertThat(removed.path("inactiveMembers").path(0).path("incompleteTaskCount").longValue()).isEqualTo(1L);
            error(send(http, owner, "DELETE", base + "/" + memberId, null), 409, "PROJECT_MEMBER_STATE_CHANGED");
            JsonNode rejoined = data(send(http, owner, "POST", base, add), 201);
            assertThat(rejoined.path("restoredIncompleteTaskCount").longValue()).isEqualTo(1L);
            assertThat(rejoined.path("inactiveMembers").isEmpty()).isTrue();
            assertThat(readPosition(memberId)).isEqualTo(88401L);
        }
    }

    @Test
    void transfersArchivedOwnershipWithVersionAndBothHistorySides() throws Exception {
        jdbc.update("""
                INSERT INTO video_projects (project_id, workspace_id, channel_id, owner_member_id, title,
                    default_video_type, status, created_by_member_id, created_at, updated_at, archived_by_member_id,
                    archived_at) VALUES (89101, 201, 401, 301, 'Archive', 'LONG', 'UPLOADED', 301,
                    CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 301, CURRENT_TIMESTAMP)
                """);
        jdbc.update("""
                INSERT INTO project_members (project_member_id, project_id, workspace_member_id, permission_level,
                    is_active, joined_at) VALUES (89201, 89101, 301, 'EDIT', TRUE, CURRENT_TIMESTAMP),
                    (89202, 89101, 302, 'EDIT', TRUE, CURRENT_TIMESTAMP)
                """);
        String base = "/api/projects/89101";
        try (HttpClient http = HttpClient.newHttpClient()) {
            error(send(http, owner, "GET", base + "/member-candidates", null), 409, "INVALID_RESOURCE_STATE");
            error(send(http, owner, "POST", base + "/transfer-owner",
                    "{\"newOwnerProjectMemberId\":89202,\"expectedVersion\":2}"), 409, "PROJECT_VERSION_CONFLICT");
            JsonNode transferred = data(send(http, owner, "POST", base + "/transfer-owner",
                    "{\"newOwnerProjectMemberId\":89202,\"expectedVersion\":0}"), 200);
            assertThat(transferred.path("archived").booleanValue()).isTrue();
            assertThat(transferred.path("ownerName").stringValue()).isEqualTo("Worker");
            assertThat(transferred.path("version").longValue()).isEqualTo(1L);
            assertThat(transferred.path("activeMembers").path(0).path("projectMemberId").longValue()).isEqualTo(89202L);
            assertThat(transferred.path("activeMembers").path(1).path("permission").stringValue()).isEqualTo("EDIT");
            JsonNode released = data(send(http, owner, "GET", base + "/members/89201/histories", null), 200);
            JsonNode assigned = data(send(http, worker, "GET", base + "/members/89202/histories", null), 200);
            assertThat(released.path(0).path("eventType").stringValue()).isEqualTo("OWNER_RELEASED");
            assertThat(assigned.path(0).path("eventType").stringValue()).isEqualTo("OWNER_ASSIGNED");
        }
    }

    private Long readPosition(long memberId) {
        return jdbc.queryForObject("SELECT last_read_message_id FROM chat_room_reads WHERE project_member_id = ?",
                Long.class, memberId);
    }

    private SessionGrant grant(long userId) throws Exception {
        jdbc.update("INSERT INTO user_policy_consents (user_id, policy_version, accepted_at) VALUES (?, 'test-v1', CURRENT_TIMESTAMP(3))",
                userId);
        return sessions.issue(issuances.prepare(InetAddress.getByName("192.0.2.74")),
                sessions.captureReplacement(null), userId, "EMAIL_PASSWORD");
    }

    private HttpResponse<String> send(HttpClient http, SessionGrant grant, String method, String path, String body)
            throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(8)).header("Authorization", "Bearer " + grant.accessToken());
        HttpRequest request = body == null ? builder.method(method, HttpRequest.BodyPublishers.noBody()).build()
                : builder.header("Content-Type", "application/json")
                        .method(method, HttpRequest.BodyPublishers.ofString(body)).build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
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
