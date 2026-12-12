package com.yms;

import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.yms.auth.service.SessionGrant;
import com.yms.auth.service.SessionIssuanceService;
import com.yms.auth.service.SessionService;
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
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "yms.test.api=catalog")
@Import(MysqlFoundationTest.Database.class)
@Sql(scripts = "/db/fixtures/foundation.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@Sql(statements = """
        INSERT INTO user_policy_consents (user_id, policy_version, accepted_at)
        VALUES (101, 'test-v1', CURRENT_TIMESTAMP(3))
             , (102, 'test-v1', CURRENT_TIMESTAMP(3))
             , (103, 'test-v1', CURRENT_TIMESTAMP(3));
        """, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class CatalogApiTest {
    private static final String WORKSPACE = "/api/workspaces/201";
    private static final String CHANNELS = WORKSPACE + "/channels";
    private static final String TYPES = WORKSPACE + "/task-types";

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
    void channelRegistrationUsesCaseSensitiveExternalIdsAndPreservesManualStatus() throws Exception {
        SessionGrant owner = session(101L);
        try (HttpClient client = HttpClient.newHttpClient()) {
            JsonNode created = data(send(client, owner, "POST", CHANNELS, """
                    {"name":"  Mix Case  ","youtubeChannelId":"  UCa_Test  ",
                     "youtubeChannelUrl":" https://youtube.com/@example ","description":"   "}
                    """), 201);
            long channelId = created.path("channelId").longValue();
            assertThat(created.path("name").stringValue()).isEqualTo("Mix Case");
            assertThat(created.path("youtubeChannelId").stringValue()).isEqualTo("UCa_Test");
            assertThat(created.path("youtubeChannelUrl").stringValue()).isEqualTo("https://youtube.com/@example");
            assertThat(created.path("description").isNull()).isTrue();
            assertThat(created.path("active").booleanValue()).isTrue();
            assertThat(created.path("integrationStatus").stringValue()).isEqualTo("MANUAL");

            data(send(client, owner, "POST", CHANNELS, """
                    {"name":"Mixed registration","youtubeChannelId":"UCA_Test"}
                    """), 201);
            error(send(client, owner, "POST", CHANNELS, """
                    {"name":"Exact duplicate","youtubeChannelId":"UCa_Test"}
                    """), 409, "DUPLICATE_YOUTUBE_CHANNEL_ID");
            error(send(client, owner, "POST", CHANNELS, """
                    {"name":"Invalid id","youtubeChannelId":"bad@value"}
                    """), 400, "INVALID_INPUT_VALUE");
            JsonNode manual = data(send(client, owner, "POST", CHANNELS, """
                    {"name":"Only name"}
                    """), 201);
            assertThat(manual.path("youtubeChannelId").isNull()).isTrue();

            JsonNode searched = data(send(client, owner, "GET", CHANNELS + "?keyword=%20mix%20case%20", null), 200);
            assertThat(searched.size()).isEqualTo(1);
            assertThat(searched.path(0).path("channelId").longValue()).isEqualTo(channelId);
            assertThat(data(send(client, owner, "GET", CHANNELS + "?keyword=%25", null), 200).size()).isZero();

            JsonNode patched = data(send(client, owner, "PATCH", CHANNELS + "/" + channelId, """
                    {"youtubeChannelUrl":null,"active":false}
                    """), 200);
            assertThat(patched.path("name").stringValue()).isEqualTo("Mix Case");
            assertThat(patched.path("integrationStatus").stringValue()).isEqualTo("MANUAL");
            assertThat(patched.path("youtubeChannelUrl").isNull()).isTrue();
            assertThat(patched.path("active").booleanValue()).isFalse();
            assertThat(data(send(client, owner, "GET", CHANNELS + "?keyword=Mix%20Case", null), 200).size())
                    .isZero();
            assertThat(data(send(client, owner, "GET", CHANNELS + "?activeOnly=false&keyword=Mix%20Case", null), 200)
                    .size()).isOne();
            data(send(client, owner, "DELETE", CHANNELS + "/" + channelId, null), 200);
            error(send(client, owner, "PATCH", CHANNELS + "/" + channelId, """
                    {"active":true}
                    """), 404, "CHANNEL_NOT_FOUND");
        }
    }

    @Test
    void taskTypesUseGeneratedNameKeyAndPreserveHistoricalReferences() throws Exception {
        SessionGrant owner = session(101L);
        try (HttpClient client = HttpClient.newHttpClient()) {
            long plain = data(send(client, owner, "POST", TYPES, """
                    {"name":"  Cafe  "}
                    """), 201).path("taskTypeId").longValue();
            data(send(client, owner, "POST", TYPES, """
                    {"name":"Caf\u00e9"}
                    """), 201);
            error(send(client, owner, "POST", TYPES, """
                    {"name":"cAFE"}
                    """), 409, "TASK_TYPE_NAME_DUPLICATED");
            JsonNode inactive = data(send(client, owner, "PATCH", TYPES + "/" + plain, """
                    {"active":false}
                    """), 200);
            assertThat(inactive.path("name").stringValue()).isEqualTo("Cafe");
            assertThat(inactive.path("active").booleanValue()).isFalse();
            error(send(client, owner, "POST", TYPES, """
                    {"name":" cafe "}
                    """), 409, "INACTIVE_TASK_TYPE_NAME_DUPLICATED");
            error(send(client, owner, "PATCH", TYPES + "/" + plain, """
                    {"name":"Caf\u00e9"}
                    """), 409, "TASK_TYPE_NAME_DUPLICATED");
            error(send(client, owner, "PATCH", TYPES + "/" + plain, """
                    {"active":null}
                    """), 400, "INVALID_INPUT_VALUE");
            data(send(client, owner, "PATCH", TYPES + "/" + plain, """
                    {"name":"cAFE","active":true}
                    """), 200);
            data(send(client, owner, "DELETE", TYPES + "/" + plain, null), 200);

            jdbc.update("""
                    UPDATE project_tasks
                       SET deleted_by_member_id = 301
                         , deleted_at = CURRENT_TIMESTAMP
                     WHERE task_type_id = 701
                    """);
            error(send(client, owner, "DELETE", TYPES + "/701", null), 409, "TASK_TYPE_IN_USE");
        }
    }

    @Test
    void enforcesWorkspaceRolesAndKeepsReferencedChannels() throws Exception {
        SessionGrant owner = session(101L);
        SessionGrant member = session(102L);
        SessionGrant outsider = session(103L);
        try (HttpClient client = HttpClient.newHttpClient()) {
            data(send(client, member, "GET", CHANNELS, null), 200);
            data(send(client, member, "GET", TYPES, null), 200);
            error(send(client, member, "GET", CHANNELS + "?activeOnly=invalid", null), 400, "INVALID_FILTER_OPTION");
            error(send(client, member, "GET", TYPES + "?activeOnly=invalid", null), 400, "INVALID_FILTER_OPTION");
            error(send(client, member, "PATCH", CHANNELS + "/401", """
                    {"active":false}
                    """), 403, "FORBIDDEN_WORKSPACE_ADMIN");
            error(send(client, member, "POST", TYPES, """
                    {"name":"Unauthorized"}
                    """), 403, "FORBIDDEN_WORKSPACE_ADMIN");
            error(send(client, outsider, "GET", CHANNELS, null), 403, "FORBIDDEN_WORKSPACE_ACCESS");
            error(send(client, outsider, "PATCH", TYPES + "/701", """
                    {"active":false}
                    """), 403, "FORBIDDEN_WORKSPACE_ACCESS");
            error(send(client, owner, "DELETE", CHANNELS + "/401", null), 409, "CHANNEL_IN_USE");
            JsonNode deactivated = data(send(client, owner, "PATCH", CHANNELS + "/401", """
                    {"active":false}
                    """), 200);
            assertThat(deactivated.path("active").booleanValue()).isFalse();
            assertThat(jdbc.queryForObject("SELECT channel_id FROM video_projects WHERE project_id = 501", Long.class))
                    .isEqualTo(401L);
        }
    }

    @Test
    void workspaceCreationProvisionsDefaultsAndCompetingAdministratorsCannotDuplicateThem() throws Exception {
        SessionGrant owner = session(101L);
        SessionGrant administrator = session(102L);
        try (HttpClient client = HttpClient.newHttpClient(); ExecutorService executor = Executors.newFixedThreadPool(2)) {
            long workspaceId = data(send(client, owner, "POST", "/api/workspaces", """
                    {"name":"Catalog Workspace"}
                    """), 201).path("workspaceId").longValue();
            String endpoint = "/api/workspaces/" + workspaceId + "/task-types";
            JsonNode defaults = data(send(client, owner, "GET", endpoint, null), 200);
            assertThat(defaults.path(0).path("name").stringValue()).isEqualTo("가편집");
            assertThat(defaults.path(1).path("name").stringValue()).isEqualTo("종합 편집");
            assertThat(defaults.path(2).path("name").stringValue()).isEqualTo("자막");
            assertThat(defaults.path(3).path("name").stringValue()).isEqualTo("썸네일");

            jdbc.update("""
                    INSERT INTO workspace_members (workspace_id, user_id, workspace_role, status, joined_at, created_at)
                    VALUES (?, 102, 'ADMIN', 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                    """, workspaceId);
            CountDownLatch start = new CountDownLatch(1);
            Future<HttpResponse<String>> first = executor.submit(() -> {
                start.await();
                return send(client, owner, "POST", endpoint, "{\"name\":\"Color pass\"}");
            });
            Future<HttpResponse<String>> second = executor.submit(() -> {
                start.await();
                return send(client, administrator, "POST", endpoint, "{\"name\":\"color PASS\"}");
            });
            start.countDown();
            HttpResponse<String> firstResult = first.get(10, TimeUnit.SECONDS);
            HttpResponse<String> secondResult = second.get(10, TimeUnit.SECONDS);
            assertThat(List.of(firstResult.statusCode(), secondResult.statusCode())).containsExactlyInAnyOrder(201, 409);
            error(firstResult.statusCode() == 409 ? firstResult : secondResult, 409, "TASK_TYPE_NAME_DUPLICATED");
            error(send(client, owner, "DELETE", endpoint + "/701", null), 404, "TASK_TYPE_NOT_FOUND");
            error(send(client, owner, "DELETE", "/api/workspaces/" + workspaceId + "/channels/401", null), 404,
                    "CHANNEL_NOT_FOUND");
        }
    }

    private SessionGrant session(long userId) throws Exception {
        String issuance = issuances.prepare(InetAddress.getByName("192.0.2.55"));
        return sessions.issue(issuance, sessions.captureReplacement(null), userId, "EMAIL_PASSWORD");
    }

    private HttpResponse<String> send(HttpClient client, SessionGrant session, String method, String path, String body)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(8)).header("Authorization", "Bearer " + session.accessToken());
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        return client.send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode data(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        return json.readTree(response.body()).path("data");
    }

    private void error(HttpResponse<String> response, int status, String errorCode) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(json.readTree(response.body()).path("errorCode").stringValue()).isEqualTo(errorCode);
    }

}
