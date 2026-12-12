package com.yms.projectgroup.controller;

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
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "yms.test.api=project-groups")
@Import(MysqlTestConfiguration.class)
@Sql(scripts = "/db/fixtures/foundation.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class ProjectGroupApiTest {
    private static final String ROOT = "/api/workspaces/201/project-groups";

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
    void groupsWithOptimisticVersionsAndPreservesDeletedProjectFinancials() throws Exception {
        jdbc.update("""
                INSERT INTO user_policy_consents (user_id, policy_version, accepted_at)
                VALUES (101, 'test-v1', CURRENT_TIMESTAMP), (102, 'test-v1', CURRENT_TIMESTAMP)
                """);
        SessionGrant owner = session(101L);
        SessionGrant member = session(102L);
        try (HttpClient client = HttpClient.newHttpClient()) {
            reject(client, member, "GET", ROOT, null, 403, "FORBIDDEN_WORKSPACE_ADMIN");
            reject(client, owner, "POST", ROOT, """
                    {"name":"Invalid","projectIds":[501,7777],"expectedProjectVersions":[
                        {"projectId":501,"expectedVersion":0},{"projectId":7777,"expectedVersion":0}]}
                    """, 404, "PROJECT_NOT_FOUND");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM project_groups", Integer.class)).isZero();

            JsonNode created = data(client, owner, "POST", ROOT, """
                    {"name":" Camera ","projectIds":[501],"expectedProjectVersions":[{"projectId":501,"expectedVersion":0}]}
                    """, 201);
            long groupId = created.path("projectGroupId").longValue();
            String group = ROOT + "/" + groupId;
            assertThat(created.path("name").stringValue()).isEqualTo("Camera");
            assertThat(created.path("actualCost").stringValue()).isEqualTo("301.00");
            assertThat(created.path("projects").path(0).path("version").longValue()).isEqualTo(1L);
            reject(client, owner, "POST", ROOT, "{\"name\":\"camera\"}", 409, "DUPLICATE_PROJECT_GROUP_NAME");
            reject(client, owner, "DELETE", group + "/projects/501?expectedVersion=0", null,
                    409, "PROJECT_VERSION_CONFLICT");

            JsonNode page = data(client, owner, "GET", ROOT + "?keyword=amera&page=99", null, 200);
            assertThat(page.path("page").longValue()).isEqualTo(1L);
            assertThat(page.path("items").path(0).path("projectGroupId").longValue()).isEqualTo(groupId);
            JsonNode emptyGroup = data(client, owner, "DELETE", group + "/projects/501?expectedVersion=1", null, 200);
            assertThat(emptyGroup.path("actualCost").stringValue()).isEqualTo("0.00");
            data(client, owner, "PATCH", group, "{\"status\":\"COMPLETED\"}", 200);
            String attach = "{\"projectIds\":[501],\"expectedProjectVersions\":[{\"projectId\":501,\"expectedVersion\":2}]}";
            reject(client, owner, "POST", group + "/projects", attach, 409, "PROJECT_GROUP_CLOSED");
            data(client, owner, "PATCH", group, "{\"status\":\"ACTIVE\"}", 200);
            data(client, owner, "POST", group + "/projects", attach, 200);
            jdbc.update("UPDATE video_projects SET deleted_at = CURRENT_TIMESTAMP WHERE project_id = 501");

            JsonNode historical = data(client, owner, "GET", group, null, 200);
            assertThat(historical.path("projectCount").intValue()).isZero();
            assertThat(historical.path("projects").size()).isZero();
            assertThat(historical.path("actualCost").stringValue()).isEqualTo("301.00");
            reject(client, owner, "DELETE", group, null, 409, "PROJECT_GROUP_IN_USE");
        }
    }

    private SessionGrant session(long userId) {
        return sessions.issue(issuances.prepare(InetAddress.getLoopbackAddress()),
                sessions.captureReplacement(null), userId, "EMAIL_PASSWORD");
    }

    private JsonNode data(HttpClient client, SessionGrant session, String method, String path, String body, int status)
            throws Exception {
        HttpResponse<String> response = send(client, session, method, path, body);
        assertThat(response.statusCode()).as("API response %s %s: %s", method, path, response.body()).isEqualTo(status);
        return json.readTree(response.body()).path("data");
    }

    private void reject(HttpClient client, SessionGrant session, String method, String path, String body, int status,
            String code) throws Exception {
        HttpResponse<String> response = send(client, session, method, path, body);
        assertThat(response.statusCode()).as("API response %s %s: %s", method, path, response.body()).isEqualTo(status);
        assertThat(json.readTree(response.body()).path("errorCode").stringValue()).isEqualTo(code);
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
}
