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
import java.util.ArrayList;
import java.util.List;

import com.yms.auth.service.SessionGrant;
import com.yms.auth.service.SessionIssuanceService;
import com.yms.auth.service.SessionService;
import com.yms.support.MysqlTestConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "yms.test.api=schedule")
@Import({MysqlTestConfiguration.class, ScheduleApiTest.FixedTime.class})
@Sql(scripts = "/db/fixtures/foundation.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@Sql(statements = """
        INSERT INTO user_policy_consents (user_id, policy_version, accepted_at)
        VALUES (101, 'test-v1', CURRENT_TIMESTAMP(3))
             , (102, 'test-v1', CURRENT_TIMESTAMP(3));

        UPDATE project_members SET permission_level = 'VIEW' WHERE project_member_id = 602;

        UPDATE project_tasks
           SET start_date = '2026-07-01', status = 'WAITING', completed_at = NULL
         WHERE project_task_id = 801;

        UPDATE project_tasks
           SET assignee_project_member_id = 601, end_date = '2026-07-01', status = 'PROGRESS', completed_at = NULL
         WHERE project_task_id = 802;

        INSERT INTO video_projects (
            project_id
          , workspace_id
          , channel_id
          , owner_member_id
          , title
          , default_video_type
          , status
          , created_by_member_id
          , created_at
          , updated_at
          , archived_by_member_id
          , archived_at
          , deleted_by_member_id
          , deleted_at
        )
        VALUES (502, 201, 401, 301, 'Cancelled', 'LONG', 'CANCELLED', 301, '2026-01-01', '2026-01-01',
                NULL, NULL, NULL, NULL)
             , (503, 201, 401, 301, 'Archived', 'LONG', 'UPLOADED', 301, '2026-01-01', '2026-01-01',
                301, '2026-06-01', NULL, NULL)
             , (504, 201, 401, 301, 'Deleted', 'LONG', 'EDITING', 301, '2026-01-01', '2026-01-01',
                NULL, NULL, 301, '2026-06-01');

        INSERT INTO project_members (project_member_id, project_id, workspace_member_id, permission_level,
                                     is_active, joined_at)
        VALUES (603, 502, 301, 'EDIT', TRUE, '2026-01-01')
             , (604, 503, 301, 'EDIT', TRUE, '2026-01-01')
             , (605, 504, 301, 'EDIT', TRUE, '2026-01-01');

        INSERT INTO project_tasks (
            project_task_id
          , project_id
          , task_type_id
          , assignee_project_member_id
          , worker_amount
          , status
          , start_date
          , end_date
          , completed_at
          , created_by_member_id
          , created_at
          , deleted_by_member_id
          , deleted_at
        )
        VALUES (811, 501, 701, 602, 10.00, 'COMPLETED', '2026-06-29', '2026-07-01', '2026-06-30',
                301, '2026-06-28', NULL, NULL)
             , (812, 501, 701, 602, 11.00, 'WAITING', NULL, NULL, NULL, 301, '2026-06-28', NULL, NULL)
             , (813, 501, 701, 602, 12.00, 'WAITING', '2026-07-02', '2026-07-02', NULL,
                301, '2026-06-28', NULL, NULL)
             , (814, 501, 701, 602, 13.00, 'WAITING', '2026-07-01', '2026-07-01', NULL,
                301, '2026-06-28', 301, '2026-06-29')
             , (815, 502, 701, 603, 14.00, 'WAITING', '2026-07-01', '2026-07-01', NULL,
                301, '2026-06-28', NULL, NULL)
             , (816, 503, 701, 604, 15.00, 'WAITING', '2026-07-01', '2026-07-01', NULL,
                301, '2026-06-28', NULL, NULL)
             , (817, 504, 701, 605, 16.00, 'WAITING', '2026-07-01', '2026-07-01', NULL,
                301, '2026-06-28', NULL, NULL);
        """, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class ScheduleApiTest {
    private static final String SCHEDULE = "/api/workspaces/201/dashboard/schedule";
    private static final String JULY_FIRST = "?startDate=2026-07-01&endDate=2026-07-01";

    @Autowired
    private SessionService sessions;
    @Autowired
    private SessionIssuanceService issuances;
    @Autowired
    private JsonMapper json;
    @LocalServerPort
    private int port;

    @Test
    void viewerSeesOwnAmountAndOnlyRawIncompleteEndDatesAreDueInSeoul() throws Exception {
        SessionGrant owner = session(101L);
        SessionGrant viewer = session(102L);
        try (HttpClient client = HttpClient.newHttpClient()) {
            JsonNode schedule = success(client, viewer, JULY_FIRST);
            JsonNode events = schedule.path("calendarEvents");
            assertThat(ids(events)).containsExactly(811L, 801L, 802L);
            assertThat(events.path(0).path("startDate").stringValue()).isEqualTo("2026-06-29");
            assertThat(events.path(1).path("startDate").stringValue()).isEqualTo("2026-07-01");
            assertThat(events.path(1).path("endDate").stringValue()).isEqualTo("2026-07-01");
            assertThat(events.path(1).path("workerAmount").stringValue()).isEqualTo("100.25");
            assertThat(events.path(2).path("startDate").stringValue()).isEqualTo("2026-07-01");
            assertThat(events.path(2).has("workerAmount")).isFalse();

            JsonNode deadlines = schedule.path("todayDeadlines");
            assertThat(ids(deadlines)).containsExactly(802L);
            assertThat(deadlines.path(0).has("workerAmount")).isFalse();
            assertThat(deadlines.path(0).has("startDate")).isFalse();
            assertThat(success(client, owner, JULY_FIRST).path("calendarEvents").path(2).path("workerAmount")
                    .stringValue()).isEqualTo("200.75");
            assertThat(ids(success(client, owner, JULY_FIRST + "&status=CANCELLED").path("calendarEvents")))
                    .containsExactly(815L);
            assertThat(success(client, viewer, JULY_FIRST + "&status=CANCELLED").path("calendarEvents").isEmpty())
                    .isTrue();
        }
    }

    @Test
    void roleMineStatusChannelAndLiteralKeywordAreIndependentAndValidated() throws Exception {
        SessionGrant viewer = session(102L);
        try (HttpClient client = HttpClient.newHttpClient()) {
            JsonNode filtered = success(client, viewer,
                    JULY_FIRST + "&status=EDITING&role=EDITOR&mineOnly=true&channelId=401&keyword=%20vIdEo%20");
            assertThat(ids(filtered.path("calendarEvents"))).containsExactly(811L, 801L);
            assertThat(filtered.path("todayDeadlines").isEmpty()).isTrue();
            assertThat(success(client, viewer, JULY_FIRST + "&role=CREATOR&mineOnly=true")
                    .path("calendarEvents").isEmpty()).isTrue();
            assertThat(ids(success(client, viewer, JULY_FIRST + "&role=CREATOR&mineOnly=false")
                    .path("todayDeadlines"))).containsExactly(802L);
            assertThat(success(client, viewer, JULY_FIRST + "&keyword=%25").path("calendarEvents").isEmpty()).isTrue();
            error(client, viewer, SCHEDULE + "?endDate=2026-07-01", 400, "INVALID_DATE_RANGE");
            error(client, viewer, SCHEDULE + "?startDate=2026-02-29&endDate=2026-07-01", 400, "INVALID_DATE_RANGE");
            error(client, viewer, SCHEDULE + "?startDate=2026-07-02&endDate=2026-07-01", 400, "INVALID_DATE_RANGE");
            error(client, viewer, SCHEDULE + JULY_FIRST + "&mineOnly=1", 400, "INVALID_INPUT_VALUE");
            error(client, viewer, SCHEDULE + JULY_FIRST + "&role=MY_TASK", 400, "INVALID_INPUT_VALUE");
            error(client, viewer, "/api/workspaces/999/dashboard/schedule" + JULY_FIRST, 403,
                    "FORBIDDEN_WORKSPACE_ACCESS");
        }
    }

    private static List<Long> ids(JsonNode rows) {
        List<Long> ids = new ArrayList<>();
        rows.forEach(row -> ids.add(row.path("taskId").longValue()));
        return ids;
    }

    private SessionGrant session(long userId) throws Exception {
        String issuance = issuances.prepare(InetAddress.getByName("192.0.2.73"));
        return sessions.issue(issuance, sessions.captureReplacement(null), userId, "EMAIL_PASSWORD");
    }

    private JsonNode success(HttpClient client, SessionGrant session, String query) throws Exception {
        HttpResponse<String> response = request(client, session, SCHEDULE + query);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json.readTree(response.body()).path("data");
    }

    private void error(HttpClient client, SessionGrant session, String path, int status, String code) throws Exception {
        HttpResponse<String> response = request(client, session, path);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(json.readTree(response.body()).path("errorCode").stringValue()).isEqualTo(code);
    }

    private HttpResponse<String> request(HttpClient client, SessionGrant session, String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(8)).header("Authorization", "Bearer " + session.accessToken()).GET().build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedTime {
        @Bean
        @Primary
        Clock scheduleClock() {
            return Clock.fixed(Instant.parse("2026-06-30T15:05:00Z"), ZoneOffset.UTC);
        }
    }
}
