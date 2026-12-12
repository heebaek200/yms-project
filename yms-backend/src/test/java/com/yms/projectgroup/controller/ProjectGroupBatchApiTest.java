package com.yms.projectgroup.controller;

import com.yms.auth.service.SessionGrant;
import com.yms.auth.service.SessionIssuanceService;
import com.yms.auth.service.SessionService;
import com.yms.support.MysqlTestConfiguration;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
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
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "yms.test.api=project-group-batch")
@Import(MysqlTestConfiguration.class)
@Sql(scripts = "/db/fixtures/foundation.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@Sql(statements = """
        INSERT INTO user_policy_consents (user_id, policy_version, accepted_at)
        VALUES (101, 'test-v1', CURRENT_TIMESTAMP(3));
        """, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class ProjectGroupBatchApiTest {
    private static final String WORKSPACE = "/api/workspaces/201";
    private static final String GROUPS = WORKSPACE + "/project-groups";

    @Autowired
    private SessionService sessions;
    @Autowired
    private SessionIssuanceService issuances;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private JsonMapper json;
    @LocalServerPort
    private int port;

    @Test
    void staleVersionInOneProjectRollsBackEntireGroupAttachment() throws Exception {
        SessionGrant owner = ownerSession();
        try (HttpClient http = HttpClient.newHttpClient()) {
            long first = createProject(http, owner, WORKSPACE, 401, "Eligible project");
            long second = createProject(http, owner, WORKSPACE, 401, "Project with older tab");
            long group = createGroup(http, owner, GROUPS, "Batch version group");
            String link = GROUPS + "/" + group + "/projects";
            call(http, owner, "PATCH", "/api/projects/" + second, Map.of("title", "Renamed", "expectedVersion", 0), 200);

            JsonNode stale = call(http, owner, "POST", link, batch(first, 0, second, 0), 409);

            assertThat(stale.path("errorCode").stringValue()).isEqualTo("PROJECT_VERSION_CONFLICT");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM video_projects WHERE project_group_id = ?",
                    Integer.class, group)).isZero();
            assertThat(projectVersion(first)).isZero();
            assertThat(projectVersion(second)).isEqualTo(1);

            JsonNode retried = call(http, owner, "POST", link, batch(first, 0, second, 1), 200).path("data");
            assertThat(retried.path("projects").size()).isEqualTo(2);
            assertThat(projectVersion(first)).isEqualTo(1);
            assertThat(projectVersion(second)).isEqualTo(2);
        }
    }

    @Test
    void owningBothWorkspacesDoesNotAllowMixingTheirGroupsAndProjects() throws Exception {
        SessionGrant owner = ownerSession();
        try (HttpClient http = HttpClient.newHttpClient()) {
            long workspaceId = call(http, owner, "POST", "/api/workspaces", Map.of("name", "Separate studio"), 201)
                    .path("data").path("workspaceId").longValue();
            String otherWorkspace = "/api/workspaces/" + workspaceId;
            String otherGroups = otherWorkspace + "/project-groups";
            long channelId = call(http, owner, "POST", otherWorkspace + "/channels", Map.of("name", "Other channel"), 201)
                    .path("data").path("channelId").longValue();
            long otherProject = createProject(http, owner, otherWorkspace, channelId, "Other studio project");
            long otherGroup = createGroup(http, owner, otherGroups, "Other studio group");
            long localGroup = createGroup(http, owner, GROUPS, "Local studio group");
            Map<String, Object> attachOtherProject = Map.of(
                    "projectIds", List.of(otherProject),
                    "expectedProjectVersions", List.of(Map.of("projectId", otherProject, "expectedVersion", 0)));

            assertThat(call(http, owner, "GET", GROUPS + "/" + otherGroup, null, 404)
                    .path("errorCode").stringValue()).isEqualTo("PROJECT_GROUP_NOT_FOUND");
            assertThat(call(http, owner, "POST", GROUPS + "/" + localGroup + "/projects", attachOtherProject, 404)
                    .path("errorCode").stringValue()).isEqualTo("PROJECT_NOT_FOUND");
            assertThat(projectVersion(otherProject)).isZero();
            assertThat(jdbc.queryForObject("SELECT project_group_id FROM video_projects WHERE project_id = ?",
                    Long.class, otherProject)).isNull();

            call(http, owner, "POST", otherGroups + "/" + otherGroup + "/projects", attachOtherProject, 200);
            assertThat(jdbc.queryForObject("SELECT project_group_id FROM video_projects WHERE project_id = ?",
                    Long.class, otherProject)).isEqualTo(otherGroup);
        }
    }

    private long createProject(HttpClient http, SessionGrant owner, String workspace, long channelId, String title)
            throws Exception {
        return call(http, owner, "POST", workspace + "/projects",
                Map.of("title", title, "channelId", channelId, "defaultVideoType", "LONG"), 201)
                .path("data").path("projectInfo").path("projectId").longValue();
    }

    private long createGroup(HttpClient http, SessionGrant owner, String groups, String name) throws Exception {
        return call(http, owner, "POST", groups, Map.of("name", name), 201)
                .path("data").path("projectGroupId").longValue();
    }

    private long projectVersion(long projectId) {
        return jdbc.queryForObject("SELECT version FROM video_projects WHERE project_id = ?", Long.class, projectId);
    }

    private static Map<String, Object> batch(long first, long firstVersion, long second, long secondVersion) {
        return Map.of("projectIds", List.of(first, second), "expectedProjectVersions", List.of(
                Map.of("projectId", first, "expectedVersion", firstVersion),
                Map.of("projectId", second, "expectedVersion", secondVersion)));
    }

    private SessionGrant ownerSession() {
        return sessions.issue(issuances.prepare(InetAddress.getLoopbackAddress()),
                sessions.captureReplacement(null), 101L, "EMAIL_PASSWORD");
    }

    private JsonNode call(HttpClient http, SessionGrant owner, String method, String path, Map<String, ?> body, int status)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(8)).header("Authorization", "Bearer " + owner.accessToken());
        HttpRequest.BodyPublisher publisher = HttpRequest.BodyPublishers.noBody();
        if (body != null) {
            request.header("Content-Type", "application/json");
            publisher = HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body));
        }
        HttpResponse<String> response = http.send(request.method(method, publisher).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("API response %s %s: %s", method, path, response.body()).isEqualTo(status);
        return json.readTree(response.body());
    }
}
