package com.yms.dashboard.controller;

import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import com.yms.auth.service.SessionGrant;
import com.yms.auth.service.SessionIssuanceService;
import com.yms.auth.service.SessionService;
import com.yms.support.MysqlTestConfiguration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "yms.test.api=dashboard-metrics")
@Import({MysqlTestConfiguration.class, DashboardMetricsApiTest.FixedTime.class})
@Sql(scripts = "/db/fixtures/foundation.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DashboardMetricsApiTest {
    private static final String DASHBOARD = "/api/workspaces/201/dashboard";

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
    void seedProjectsWithDifferentVisibilityAndAssignments() {
        jdbc.update("""
                INSERT INTO user_policy_consents (user_id, policy_version, accepted_at)
                VALUES (101, 'test-v1', '2026-12-19 10:00:00')
                     , (102, 'test-v1', '2026-12-19 10:00:00')
                     , (103, 'test-v1', '2026-12-19 10:00:00')
                """);
        jdbc.update("""
                INSERT INTO video_projects (project_id, workspace_id, channel_id, owner_member_id, title,
                    default_video_type, status, created_by_member_id, created_at, updated_at,
                    archived_by_member_id, archived_at, deleted_by_member_id, deleted_at)
                VALUES (9901, 201, 401, 301, 'Team only', 'LONG', 'PLANNING', 301,
                        '2026-12-19 10:00:00', '2026-12-19 10:00:00', NULL, NULL, NULL, NULL)
                     , (9902, 201, 401, 301, 'Archived', 'LONG', 'UPLOADED', 301,
                        '2026-12-19 10:00:00', '2026-12-19 10:00:00', 301, '2026-12-19 11:00:00', NULL, NULL)
                     , (9903, 201, 401, 301, 'Deleted', 'LONG', 'PLANNING', 301,
                        '2026-12-19 10:00:00', '2026-12-19 10:00:00', NULL, NULL, 301, '2026-12-19 11:00:00')
                     , (9904, 201, 401, 301, 'No tasks', 'LONG', 'REVIEW', 301,
                        '2026-12-19 10:00:00', '2026-12-19 10:00:00', NULL, NULL, NULL, NULL)
                """);
        jdbc.update("""
                INSERT INTO project_members (project_member_id, project_id, workspace_member_id, permission_level,
                    is_active, joined_at, left_at)
                VALUES (99201, 9901, 301, 'EDIT', TRUE, '2026-12-19 10:00:00', NULL)
                     , (99202, 9901, 302, 'EDIT', FALSE, '2026-12-19 10:00:00', '2026-12-19 11:00:00')
                     , (99203, 9902, 302, 'EDIT', TRUE, '2026-12-19 10:00:00', NULL)
                     , (99204, 9903, 302, 'EDIT', TRUE, '2026-12-19 10:00:00', NULL)
                """);
        jdbc.update("""
                INSERT INTO project_tasks (project_task_id, project_id, task_type_id, content,
                    assignee_project_member_id, end_date, worker_amount, status, created_by_member_id, created_at,
                    deleted_by_member_id, deleted_at)
                VALUES (99101, 501, 701, 'Overdue', 602, '2026-12-20', 0, 'WAITING', 301,
                        '2026-12-19 10:00:00', NULL, NULL)
                     , (99102, 501, 701, 'Three days away', 602, '2026-12-25', 0, 'REVIEW', 301,
                        '2026-12-19 10:00:00', NULL, NULL)
                     , (99103, 501, 701, 'No end date', 602, NULL, 0, 'PROGRESS', 301,
                        '2026-12-19 10:00:00', NULL, NULL)
                     , (99104, 501, 701, 'Four days away', 602, '2026-12-26', 0, 'WAITING', 301,
                        '2026-12-19 10:00:00', NULL, NULL)
                     , (99105, 501, 701, 'Today in Seoul', 602, '2026-12-22', 0, 'WAITING', 301,
                        '2026-12-19 10:00:00', NULL, NULL)
                     , (99106, 501, 701, 'Deleted task', 602, '2026-12-22', 0, 'REVIEW', 301,
                        '2026-12-19 10:00:00', 301, '2026-12-19 11:00:00')
                     , (99110, 9901, 701, 'Retained assignment', 99202, '2026-12-22', 0, 'PROGRESS', 301,
                        '2026-12-19 10:00:00', NULL, NULL)
                     , (99111, 9902, 701, 'Archived project task', 99203, '2026-12-22', 0, 'REVIEW', 301,
                        '2026-12-19 10:00:00', NULL, NULL)
                     , (99112, 9903, 701, 'Deleted project task', 99204, '2026-12-22', 0, 'REVIEW', 301,
                        '2026-12-19 10:00:00', NULL, NULL)
                """);
        owner = grant(101);
        worker = grant(102);
        outsider = grant(103);
    }

    @Test
    void scopesSummaryAndCountsOnlyDatedTasksForMyDueCardWithSeoulDayBoundaries() throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            JsonNode workerSummary = get(client, worker, DASHBOARD + "/summary", 200).path("data");
            assertThat(workerSummary.path("progressProjectCount").longValue()).isEqualTo(1);
            assertThat(workerSummary.path("myDueTaskCount").longValue()).isEqualTo(4);
            assertThat(workerSummary.path("reviewTaskCount").longValue()).isEqualTo(1);
            assertThat(workerSummary.path("dueSoonTaskCount").longValue()).isEqualTo(2);

            JsonNode ownerSummary = get(client, owner, DASHBOARD + "/summary", 200).path("data");
            assertThat(ownerSummary.path("progressProjectCount").longValue()).isEqualTo(3);
            assertThat(ownerSummary.path("myDueTaskCount").longValue()).isZero();
            assertThat(ownerSummary.path("reviewTaskCount").longValue()).isEqualTo(1);
            assertThat(ownerSummary.path("dueSoonTaskCount").longValue()).isEqualTo(3);
            assertThat(get(client, outsider, DASHBOARD + "/summary", 403).path("errorCode").stringValue())
                    .isEqualTo("FORBIDDEN_WORKSPACE_ACCESS");
        }
    }

    @Test
    void showsOperationalMetricsOnlyToManagersAndKeepsIncompleteFormerAssignments() throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            JsonNode data = get(client, owner, DASHBOARD + "/operations", 200).path("data");
            JsonNode distribution = data.path("statusDistribution");
            assertThat(distribution.size()).isEqualTo(5);
            assertThat(distribution.path(0).path("status").stringValue()).isEqualTo("PLANNING");
            assertThat(distribution.path(0).path("count").longValue()).isEqualTo(1);
            assertThat(distribution.path(3).path("status").stringValue()).isEqualTo("UPLOADED");
            assertThat(distribution.path(3).path("count").longValue()).isZero();
            assertThat(distribution.path(4).path("status").stringValue()).isEqualTo("CANCELLED");
            assertThat(distribution.path(4).path("count").longValue()).isZero();

            JsonNode projects = data.path("projectProgress");
            assertThat(projects.size()).isEqualTo(3);
            assertThat(projects.path(0).path("projectId").longValue()).isEqualTo(9904);
            assertThat(projects.path(0).path("progressPercent").isNull()).isTrue();
            assertThat(projects.path(1).path("projectId").longValue()).isEqualTo(9901);
            assertThat(projects.path(1).path("progressPercent").decimalValue()).isZero();
            assertThat(projects.path(2).path("completedTaskCount").longValue()).isEqualTo(2);
            assertThat(projects.path(2).path("totalTaskCount").longValue()).isEqualTo(7);
            assertThat(projects.path(2).path("progressPercent").decimalValue()).isEqualByComparingTo("28.57");

            JsonNode loads = data.path("workerLoad");
            assertThat(loads.size()).isEqualTo(1);
            assertThat(loads.path(0).path("workspaceMemberId").longValue()).isEqualTo(302);
            assertThat(loads.path(0).path("name").stringValue()).isEqualTo("Worker");
            assertThat(loads.path(0).path("assignedTaskCount").longValue()).isEqualTo(6);
            assertThat(loads.path(0).path("inProgressTaskCount").longValue()).isEqualTo(2);
            assertThat(get(client, worker, DASHBOARD + "/operations", 403).path("errorCode").stringValue())
                    .isEqualTo("FORBIDDEN_WORKSPACE_ADMIN");
            assertThat(get(client, outsider, DASHBOARD + "/operations", 403).path("errorCode").stringValue())
                    .isEqualTo("FORBIDDEN_WORKSPACE_ACCESS");
            assertThat(get(client, owner, "/api/workspaces/0/dashboard/operations", 400).path("errorCode").stringValue())
                    .isEqualTo("INVALID_INPUT_VALUE");
        }
    }

    private SessionGrant grant(long userId) {
        return sessions.issue(issuances.prepare(InetAddress.getLoopbackAddress()), sessions.captureReplacement(null),
                userId, "EMAIL_PASSWORD");
    }

    private JsonNode get(HttpClient client, SessionGrant session, String path, int expectedStatus) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer " + session.accessToken()).build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(expectedStatus);
        return json.readTree(response.body());
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedTime {
        @Bean
        @Primary
        Clock metricsClock() {
            return Clock.fixed(Instant.parse("2026-12-21T16:15:00Z"), ZoneOffset.UTC);
        }
    }
}
