package com.yms;

import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;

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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "yms.test.api=profile")
@Import(MysqlFoundationTest.Database.class)
class ProfileApiTest {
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
    void requiresAuthenticationAndPreservesOmittedProfileFieldsAndFirstCompletion() throws Exception {
        jdbc.update("""
                INSERT INTO users (user_id, email, name, created_at)
                VALUES (4101, 'profile-api@example.test', 'Original', CURRENT_TIMESTAMP)
                """);
        jdbc.update("""
                INSERT INTO user_policy_consents (user_id, policy_version, accepted_at)
                VALUES (4101, 'test-v1', CURRENT_TIMESTAMP(3))
                """);
        jdbc.update("""
                INSERT INTO google_identities (user_id, issuer, subject, created_at)
                VALUES (4101, 'https://accounts.google.com', 'test-profile-4101', CURRENT_TIMESTAMP)
                """);
        SessionGrant session = sessions.issue(issuances.prepare(InetAddress.getLoopbackAddress()),
                sessions.captureReplacement(null), 4101L, "EMAIL_PASSWORD");
        try (HttpClient client = HttpClient.newHttpClient()) {
            assertThat(client.send(profileRequest().build(), HttpResponse.BodyHandlers.ofString()).statusCode())
                    .isEqualTo(401);
            JsonNode first = data(client.send(authenticatedRequest(session).build(), HttpResponse.BodyHandlers.ofString()));
            assertThat(first.path("email").stringValue()).isEqualTo("profile-api@example.test");
            assertThat(first.path("googleLinked").booleanValue()).isTrue();
            assertThat(first.path("roles").isEmpty()).isTrue();

            JsonNode nameOnly = data(patch(client, session, "{\"name\":\"  New name  \"}"));
            assertThat(nameOnly.path("name").stringValue()).isEqualTo("New name");
            assertThat(nameOnly.path("profileSetupRequired").booleanValue()).isTrue();

            for (String input : List.of("{}", "{\"name\":null,\"roles\":[\"EDITOR\"]}",
                    "{\"name\":\"Altered\",\"roles\":null}", "{\"roles\":[]}", "{\"roles\":[\"OWNER\"]}")) {
                HttpResponse<String> rejected = patch(client, session, input);
                assertThat(rejected.statusCode()).isEqualTo(400);
                assertThat(json.readTree(rejected.body()).path("errorCode").stringValue())
                        .isEqualTo("INVALID_INPUT_VALUE");
            }

            JsonNode rolesOnly = data(patch(client, session, "{\"roles\":[\"EDITOR\",\"CREATOR\"]}"));
            assertThat(rolesOnly.path("name").stringValue()).isEqualTo("New name");
            assertThat(rolesOnly.path("profileSetupRequired").booleanValue()).isFalse();
            assertThat(rolesOnly.path("roles").size()).isEqualTo(2);
            String completion = completion();
            assertThat(completion).isNotNull();

            JsonNode replaced = data(patch(client, session, "{\"roles\":[\"EDITOR\"]}"));
            assertThat(replaced.path("roles").path(0).stringValue()).isEqualTo("EDITOR");
            assertThat(replaced.path("roles").size()).isEqualTo(1);
            assertThat(completion()).isEqualTo(completion);
            assertThat(jdbc.queryForObject("""
                    SELECT is_active FROM user_roles WHERE user_id = 4101 AND role_name = 'CREATOR'
                    """, Boolean.class)).isFalse();
        }
    }

    private String completion() {
        return jdbc.queryForObject("SELECT profile_setup_completed_at FROM users WHERE user_id = 4101", String.class);
    }

    private JsonNode data(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body()).path("data");
    }

    private HttpResponse<String> patch(HttpClient client, SessionGrant session, String body) throws Exception {
        HttpRequest request = authenticatedRequest(session).header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString(body)).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest.Builder authenticatedRequest(SessionGrant session) {
        return profileRequest().header("Authorization", "Bearer " + session.accessToken());
    }

    private HttpRequest.Builder profileRequest() {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/users/me/profile"))
                .timeout(Duration.ofSeconds(8));
    }
}
