package com.yms.channel.controller;

import java.net.InetAddress;

import com.yms.auth.service.SessionGrant;
import com.yms.auth.service.SessionIssuanceService;
import com.yms.auth.service.SessionService;
import com.yms.support.ApiTestClient;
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
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "yms.test.api=channel-catalog")
@Import(MysqlTestConfiguration.class)
@Sql(scripts = "/db/fixtures/foundation.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@Sql(statements = """
        INSERT INTO user_policy_consents (user_id, policy_version, accepted_at)
        VALUES (101, 'test-v1', CURRENT_TIMESTAMP(3))
             , (102, 'test-v1', CURRENT_TIMESTAMP(3))
             , (103, 'test-v1', CURRENT_TIMESTAMP(3));
        """, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class ChannelApiTest {
    private static final String WORKSPACE = "/api/workspaces/201";
    private static final String CHANNELS = WORKSPACE + "/channels";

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
        try (ApiTestClient client = new ApiTestClient(port, json)) {
            JsonNode created = client.data(client.send(owner, "POST", CHANNELS, """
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

            client.data(client.send(owner, "POST", CHANNELS, """
                    {"name":"Mixed registration","youtubeChannelId":"UCA_Test"}
                    """), 201);
            client.error(client.send(owner, "POST", CHANNELS, """
                    {"name":"Exact duplicate","youtubeChannelId":"UCa_Test"}
                    """), 409, "DUPLICATE_YOUTUBE_CHANNEL_ID");
            client.error(client.send(owner, "POST", CHANNELS, """
                    {"name":"Invalid id","youtubeChannelId":"bad@value"}
                    """), 400, "INVALID_INPUT_VALUE");
            JsonNode manual = client.data(client.send(owner, "POST", CHANNELS, """
                    {"name":"Only name"}
                    """), 201);
            assertThat(manual.path("youtubeChannelId").isNull()).isTrue();

            JsonNode searched = client.data(client.send(owner, "GET", CHANNELS + "?keyword=%20mix%20case%20", null), 200);
            assertThat(searched.size()).isEqualTo(1);
            assertThat(searched.path(0).path("channelId").longValue()).isEqualTo(channelId);
            assertThat(client.data(client.send(owner, "GET", CHANNELS + "?keyword=%25", null), 200).size()).isZero();

            JsonNode patched = client.data(client.send(owner, "PATCH", CHANNELS + "/" + channelId, """
                    {"youtubeChannelUrl":null,"active":false}
                    """), 200);
            assertThat(patched.path("name").stringValue()).isEqualTo("Mix Case");
            assertThat(patched.path("integrationStatus").stringValue()).isEqualTo("MANUAL");
            assertThat(patched.path("youtubeChannelUrl").isNull()).isTrue();
            assertThat(patched.path("active").booleanValue()).isFalse();
            assertThat(client.data(client.send(owner, "GET", CHANNELS + "?keyword=Mix%20Case", null), 200).size())
                    .isZero();
            assertThat(client.data(client.send(owner, "GET", CHANNELS + "?activeOnly=false&keyword=Mix%20Case", null), 200)
                    .size()).isOne();
            client.data(client.send(owner, "DELETE", CHANNELS + "/" + channelId, null), 200);
            client.error(client.send(owner, "PATCH", CHANNELS + "/" + channelId, """
                    {"active":true}
                    """), 404, "CHANNEL_NOT_FOUND");
        }
    }

    @Test
    void enforcesWorkspaceRolesAndKeepsReferencedChannels() throws Exception {
        SessionGrant owner = session(101L);
        SessionGrant member = session(102L);
        SessionGrant outsider = session(103L);
        try (ApiTestClient client = new ApiTestClient(port, json)) {
            client.data(client.send(member, "GET", CHANNELS, null), 200);
            client.error(client.send(member, "GET", CHANNELS + "?activeOnly=invalid", null), 400, "INVALID_FILTER_OPTION");
            client.error(client.send(member, "PATCH", CHANNELS + "/401", """
                    {"active":false}
                    """), 403, "FORBIDDEN_WORKSPACE_ADMIN");
            client.error(client.send(outsider, "GET", CHANNELS, null), 403, "FORBIDDEN_WORKSPACE_ACCESS");
            client.error(client.send(owner, "DELETE", CHANNELS + "/401", null), 409, "CHANNEL_IN_USE");
            JsonNode deactivated = client.data(client.send(owner, "PATCH", CHANNELS + "/401", """
                    {"active":false}
                    """), 200);
            assertThat(deactivated.path("active").booleanValue()).isFalse();
            assertThat(jdbc.queryForObject("SELECT channel_id FROM video_projects WHERE project_id = 501", Long.class))
                    .isEqualTo(401L);
        }
    }

    @Test
    void cannotDeleteAChannelThroughAnotherManagedWorkspace() throws Exception {
        SessionGrant owner = session(101L);
        try (ApiTestClient client = new ApiTestClient(port, json)) {
            long workspaceId = client.data(client.send(owner, "POST", "/api/workspaces", """
                    {"name":"Other channel workspace"}
                    """), 201).path("workspaceId").longValue();
            client.error(client.send(owner, "DELETE", "/api/workspaces/" + workspaceId + "/channels/401", null),
                    404, "CHANNEL_NOT_FOUND");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM channels WHERE channel_id = 401", Integer.class))
                    .isOne();
        }
    }

    private SessionGrant session(long userId) throws Exception {
        String issuance = issuances.prepare(InetAddress.getByName("192.0.2.55"));
        return sessions.issue(issuance, sessions.captureReplacement(null), userId, "EMAIL_PASSWORD");
    }
}
