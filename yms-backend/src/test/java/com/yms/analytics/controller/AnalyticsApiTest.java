package com.yms.analytics.controller;

import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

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
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "yms.test.api=analytics")
@Import(MysqlTestConfiguration.class)
@Sql(scripts = "/db/fixtures/foundation.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AnalyticsApiTest {
    private static final String PROJECT = "?scopeType=PROJECT";
    private static final String GROUP = "?scopeType=PROJECT_GROUP";
    private static final String PERIOD = "&startDate=2026-01-10&endDate=2026-01-10";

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
    private SessionGrant member;
    private SessionGrant otherOwner;

    @BeforeAll
    void seedFinancialSources() {
        jdbc.update("""
                INSERT INTO user_policy_consents (user_id, policy_version, accepted_at)
                VALUES (101, 'test-v1', CURRENT_TIMESTAMP), (102, 'test-v1', CURRENT_TIMESTAMP),
                       (103, 'test-v1', CURRENT_TIMESTAMP)
                """);
        jdbc.update("""
                INSERT INTO workspaces (workspace_id, name, is_deleted, created_at)
                VALUES (202, 'Other Team', FALSE, '2026-01-01 00:00:00')
                """);
        jdbc.update("""
                INSERT INTO workspace_members (workspace_member_id, workspace_id, user_id, workspace_role, status,
                                               joined_at, created_at)
                VALUES (303, 202, 103, 'OWNER', 'ACTIVE', '2026-01-01 00:00:00', '2026-01-01 00:00:00')
                """);
        jdbc.update("""
                INSERT INTO channels (channel_id, workspace_id, name, integration_status, is_active, created_at)
                VALUES (402, 202, 'Other Channel', 'MANUAL', TRUE, '2026-01-01 00:00:00')
                """);
        jdbc.update("""
                INSERT INTO project_groups (project_group_id, workspace_id, name, status, created_by_member_id,
                                            created_at)
                VALUES (901, 201, 'First Group', 'ACTIVE', 301, '2026-01-01 00:00:00'),
                       (920, 202, 'Unrelated Group', 'ACTIVE', 303, '2026-01-01 00:00:00')
                """);
        jdbc.update("UPDATE video_projects SET project_group_id = 901 WHERE project_id = 501");
        jdbc.update("""
                INSERT INTO video_projects (project_id, workspace_id, channel_id, project_group_id, owner_member_id,
                    title, default_video_type, status, created_by_member_id, created_at, updated_at,
                    archived_by_member_id, archived_at, deleted_by_member_id, deleted_at)
                VALUES (512, 201, 401, 901, 301, 'Deleted Source', 'LONG', 'EDITING', 301, '2026-01-01 00:00:00',
                        '2026-01-01 00:00:00', NULL, NULL, 301, '2026-01-15 00:00:00'),
                       (513, 201, 401, 901, 301, 'Archived Source', 'LONG', 'UPLOADED', 301, '2026-01-01 00:00:00',
                        '2026-01-01 00:00:00', 301, '2026-01-15 00:00:00', NULL, NULL),
                       (530, 202, 402, 920, 303, 'Unrelated Project', 'LONG', 'EDITING', 303,
                        '2026-01-01 00:00:00', '2026-01-01 00:00:00', NULL, NULL, NULL, NULL)
                """);
        jdbc.update("""
                INSERT INTO project_members (project_member_id, project_id, workspace_member_id, permission_level,
                                             is_active, joined_at)
                VALUES (6101, 512, 302, 'EDIT', TRUE, '2026-01-01 00:00:00'),
                       (6102, 513, 302, 'EDIT', TRUE, '2026-01-01 00:00:00')
                """);
        jdbc.update("""
                INSERT INTO project_tasks (project_task_id, project_id, task_type_id, content,
                    assignee_project_member_id, worker_amount, status, completed_at, created_by_member_id,
                    created_at, deleted_by_member_id, deleted_at)
                VALUES (810, 512, 701, 'Seoul day begins', 6101, 40.50, 'COMPLETED', '2026-01-09 15:00:00',
                        301, '2026-01-01 00:00:00', NULL, NULL),
                       (811, 513, 701, 'Seoul close', 6102, 12.34, 'COMPLETED', '2026-01-10 14:59:59',
                        301, '2026-01-01 00:00:00', NULL, NULL),
                       (812, 513, 701, 'Already tomorrow', 6102, 999.00, 'COMPLETED', '2026-01-10 15:00:00',
                        301, '2026-01-01 00:00:00', NULL, NULL),
                       (813, 513, 701, 'Deleted task', 6102, 999.00, 'COMPLETED', '2026-01-10 14:00:00',
                        301, '2026-01-01 00:00:00', 301, '2026-01-10 14:30:00'),
                       (814, 501, 701, 'Planned only', 602, 999.00, 'PROGRESS', NULL,
                        301, '2026-01-01 00:00:00', NULL, NULL)
                """);
        jdbc.update("""
                INSERT INTO settlements (settlement_id, workspace_id, worker_member_id, period_start, period_end,
                    total_amount, status, created_by_member_id, created_at, confirmed_by_member_id, confirmed_at)
                VALUES (915, 201, 302, '2026-01-10', '2026-01-10', 100.25, 'CONFIRMED', 301,
                        '2026-01-12 00:00:00', 301, '2026-01-12 00:00:00')
                """);
        jdbc.update("""
                INSERT INTO settlement_items (settlement_id, project_task_id, amount_snapshot, completed_at_snapshot)
                VALUES (915, 801, 100.25, '2026-01-10 03:00:00')
                """);
        seedLedger();
        owner = session(101);
        member = session(102);
        otherOwner = session(103);
    }

    @Test
    void calculatesPeriodAndRollupsWithoutDoubleCountingSettledWorkAndDirectLedger() throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            JsonNode project = request(client, owner, 201, PROJECT + PERIOD + "&projectId=501", 200).path("data");
            financial(project.path("financial"), "111.00", "333.33", "222.33");
            assertThat(project.path("financial").path("roi").stringValue()).isEqualTo("200.297297");
            assertThat(project.path("financial").path("revenueCostRatio").stringValue()).isEqualTo("3.002973");
            assertThat(project.path("projectGroups").size()).isZero();

            JsonNode grouped = request(client, owner, 201, GROUP + PERIOD, 200).path("data");
            financial(grouped.path("financial"), "186.34", "398.33", "211.99");
            JsonNode group = grouped.path("projectGroups").path(0);
            assertThat(group.path("projectGroupId").longValue()).isEqualTo(901L);
            assertThat(group.path("directFinancial").path("includedInTotals").booleanValue()).isTrue();
            assertThat(totalsByType(grouped)).containsExactlyInAnyOrderEntriesOf(
                    Map.of("SPONSORSHIP", "333.33", "OTHER", "5.00", "MERCHANDISE", "60.00"));
            assertThat(findProject(grouped, 512).path("deleted").booleanValue()).isTrue();
            assertThat(findProject(grouped, 513).path("archived").booleanValue()).isTrue();

            JsonNode byChannel = request(client, owner, 201, GROUP + PERIOD + "&channelId=401", 200).path("data");
            financial(byChannel.path("financial"), "166.34", "338.33", "171.99");
            JsonNode excluded = byChannel.path("projectGroups").path(0).path("directFinancial");
            assertThat(excluded.path("actualCost").stringValue()).isEqualTo("20.00");
            assertThat(excluded.path("includedInTotals").booleanValue()).isFalse();
            assertThat(totalsByType(byChannel)).doesNotContainKey("MERCHANDISE");

            JsonNode byProject = request(client, owner, 201, GROUP + PERIOD + "&projectId=501", 200).path("data");
            assertThat(byProject.path("projects").size()).isOne();
            financial(byProject.path("financial"), "131.00", "393.33", "262.33");
        }
    }

    @Test
    void respectsWorkspaceScopedFiltersAndReturnsAnExplicitlySelectedEmptyGroup() throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            String noProjects = GROUP + PERIOD + "&projectStatus=CANCELLED";
            JsonNode empty = request(client, owner, 201, noProjects, 200).path("data");
            assertThat(empty.path("projectGroups").size()).isZero();
            financial(empty.path("financial"), "0.00", "0.00", "0.00");
            assertThat(empty.path("financial").path("roi").isNull()).isTrue();
            assertThat(empty.path("financial").path("revenueCostRatio").isNull()).isTrue();
            JsonNode selected = request(client, owner, 201, noProjects + "&projectGroupId=901", 200).path("data");
            assertThat(selected.path("projects").size()).isZero();
            assertThat(selected.path("projectGroups").size()).isOne();
            financial(selected.path("financial"), "20.00", "60.00", "40.00");

            reject(client, member, 201, PROJECT, 403, "FORBIDDEN_FINANCE_ACCESS");
            reject(client, otherOwner, 201, PROJECT, 403, "FORBIDDEN_WORKSPACE_ACCESS");
            reject(client, owner, 201, PROJECT + "&channelId=402", 404, "CHANNEL_NOT_FOUND");
            reject(client, owner, 201, GROUP + "&projectGroupId=920", 404, "PROJECT_GROUP_NOT_FOUND");
            reject(client, owner, 201, PROJECT + "&projectId=530", 404, "PROJECT_NOT_FOUND");
            reject(client, owner, 201, GROUP + "&startDate=2026-02-30", 400, "INVALID_DATE_RANGE");
            reject(client, owner, 201, GROUP + "&projectStatus=ACTIVE", 400, "INVALID_FILTER_OPTION");
        }
    }

    private void seedLedger() {
        jdbc.update("""
                INSERT INTO expenses (workspace_id, scope_type, channel_id, project_group_id, project_id, expense_type,
                    amount, occurred_on, status, recorded_by_member_id, recorded_at)
                VALUES (201, 'PROJECT', NULL, NULL, 501, 'STUDIO', 10.75, '2026-01-10', 'ACTIVE', 301, UTC_TIMESTAMP()),
                       (201, 'PROJECT', NULL, NULL, 501, 'STUDIO', 999.00, '2026-01-10', 'VOIDED', 301, UTC_TIMESTAMP()),
                       (201, 'PROJECT', NULL, NULL, 512, 'STUDIO', 2.50, '2026-01-10', 'ACTIVE', 301, UTC_TIMESTAMP()),
                       (201, 'PROJECT_GROUP', NULL, 901, NULL, 'STUDIO', 20.00, '2026-01-10', 'ACTIVE', 301, UTC_TIMESTAMP()),
                       (201, 'CHANNEL', 401, NULL, NULL, 'STUDIO', 999.00, '2026-01-10', 'ACTIVE', 301, UTC_TIMESTAMP())
                """);
        jdbc.update("""
                INSERT INTO revenues (workspace_id, scope_type, channel_id, project_group_id, project_id, revenue_type,
                    amount, occurred_on, status, recorded_by_member_id, recorded_at)
                VALUES (201, 'PROJECT', NULL, NULL, 501, 'SPONSORSHIP', 333.33, '2026-01-10', 'ACTIVE', 301, UTC_TIMESTAMP()),
                       (201, 'PROJECT', NULL, NULL, 512, 'OTHER', 5.00, '2026-01-10', 'ACTIVE', 301, UTC_TIMESTAMP()),
                       (201, 'PROJECT_GROUP', NULL, 901, NULL, 'MERCHANDISE', 60.00, '2026-01-10', 'ACTIVE', 301, UTC_TIMESTAMP()),
                       (201, 'WORKSPACE', NULL, NULL, NULL, 'AFFILIATE', 999.00, '2026-01-10', 'ACTIVE', 301, UTC_TIMESTAMP()),
                       (201, 'PROJECT', NULL, NULL, 501, 'OTHER', 100.00, '2026-01-11', 'ACTIVE', 301, UTC_TIMESTAMP())
                """);
    }

    private static void financial(JsonNode data, String cost, String revenue, String profit) {
        assertThat(data.path("actualCost").stringValue()).isEqualTo(cost);
        assertThat(data.path("actualRevenue").stringValue()).isEqualTo(revenue);
        assertThat(data.path("profit").stringValue()).isEqualTo(profit);
    }

    private static JsonNode findProject(JsonNode data, long id) {
        for (JsonNode row : data.path("projects")) {
            if (row.path("projectId").longValue() == id) {
                return row;
            }
        }
        throw new AssertionError("Missing projectId " + id);
    }

    private static Map<String, String> totalsByType(JsonNode data) {
        Map<String, String> amounts = new HashMap<>();
        data.path("revenueByType").forEach(row -> amounts.put(row.path("revenueType").stringValue(),
                row.path("amount").stringValue()));
        return amounts;
    }

    private SessionGrant session(long userId) {
        return sessions.issue(issuances.prepare(InetAddress.getLoopbackAddress()),
                sessions.captureReplacement(null), userId, "EMAIL_PASSWORD");
    }

    private void reject(HttpClient client, SessionGrant session, long workspaceId, String query, int status,
            String code) throws Exception {
        assertThat(request(client, session, workspaceId, query, status).path("errorCode").stringValue())
                .isEqualTo(code);
    }

    private JsonNode request(HttpClient client, SessionGrant session, long workspaceId, String query, int status)
            throws Exception {
        URI uri = URI.create("http://127.0.0.1:" + port + "/api/workspaces/" + workspaceId + "/analytics" + query);
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(8))
                .header("Authorization", "Bearer " + session.accessToken()).GET().build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("API response %s: %s", query, response.body()).isEqualTo(status);
        return json.readTree(response.body());
    }
}
