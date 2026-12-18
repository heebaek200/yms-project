package com.yms.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import com.yms.auth.service.OpaqueTokens;
import com.yms.auth.service.SessionGrant;
import com.yms.auth.service.SessionIssuanceService;
import com.yms.auth.service.SessionService;
import com.yms.auth.service.SignupMailService;
import com.yms.integration.google.GoogleIdentity;
import com.yms.integration.google.GoogleOidcClient;
import com.yms.integration.mail.MailGateway;
import com.yms.support.MysqlTestConfiguration;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(MysqlTestConfiguration.class)
class GoogleAuthIntegrationTest {
    private static final String ORIGIN = "http://localhost:5173";
    private static final String ISSUER = "https://accounts.google.com";
    private static final String REVISION = OpaqueTokens.encode(new byte[16]);
    private static final String OTHER_REVISION = OpaqueTokens.encode(new byte[] {1, 0, 0, 0, 0, 0, 0, 0,
            0, 0, 0, 0, 0, 0, 0, 0});

    private final HttpClient client = HttpClient.newHttpClient();
    private final LinkedBlockingQueue<String> googleLinks = new LinkedBlockingQueue<>();
    private final LinkedBlockingQueue<String> googleHtml = new LinkedBlockingQueue<>();

    @LocalServerPort
    private int port;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private JsonMapper json;
    @Autowired
    private SessionService sessions;
    @Autowired
    private SessionIssuanceService issuances;
    @Autowired
    private SignupMailService signupMail;
    @MockitoBean
    private GoogleOidcClient oidc;
    @MockitoBean
    private MailGateway gateway;

    @BeforeEach
    void stubProvider() {
        when(oidc.createRequest(anyString())).thenAnswer(invocation -> OAuth2AuthorizationRequest.authorizationCode()
                .authorizationUri("https://provider.example/authorize").clientId("test-client")
                .redirectUri(ORIGIN + "/api/auth/google/callback").state(invocation.getArgument(0, String.class))
                .scope("openid").build());
        doAnswer(invocation -> {
            String body = invocation.getArgument(2, String.class);
            if (body.contains("/signup/google/confirm")) {
                googleHtml.offer(invocation.getArgument(3, String.class));
                googleLinks.offer(body.substring(body.lastIndexOf("#token=") + 7));
            }
            return null;
        }).when(gateway).deliver(anyString(), anyString(), anyString(), anyString());
    }

    @AfterEach
    void closeClient() {
        client.close();
    }

    @Test
    void trustedSignupConsumesTheResultOnceAndLaterLoginKeepsTheOriginalEmail() throws Exception {
        String address = "trusted-first@gmail.com";
        stubIdentity("trusted", "subject-one", address, true);
        Attempt first = loginAttempt();
        HttpResponse<String> callback = callback(first, "trusted", null);
        assertRedirect(callback, "/?google=complete");
        assertThat(callback.headers().allValues("Set-Cookie")).isEmpty();

        HttpResponse<String> stale = send(completion(first, OTHER_REVISION, prepare(), null));
        assertThat(stale.statusCode()).isEqualTo(409);
        assertThat(data(stale).path("errorCode").stringValue()).isEqualTo("AUTH_SESSION_CHANGED");
        assertThat(countUsers(address)).isZero();

        CompletableFuture<HttpResponse<String>> left = client.sendAsync(completion(first, REVISION, prepare(), null),
                HttpResponse.BodyHandlers.ofString());
        CompletableFuture<HttpResponse<String>> right = client.sendAsync(completion(first, REVISION, prepare(), null),
                HttpResponse.BodyHandlers.ofString());
        HttpResponse<String> a = left.get(10, TimeUnit.SECONDS);
        HttpResponse<String> b = right.get(10, TimeUnit.SECONDS);
        assertThat(List.of(a.statusCode(), b.statusCode())).containsExactlyInAnyOrder(200, 400);
        HttpResponse<String> success = a.statusCode() == 200 ? a : b;
        assertThat(cookie(success, "yms_session")).contains("Path=/api/auth", "Max-Age=28800", "Secure", "HttpOnly");
        assertThat(data(success).path("data").path("profileSetupRequired").booleanValue()).isTrue();
        assertThat(countUsers(address)).isEqualTo(1);

        stubIdentity("renamed", "subject-one", "changed-provider-address@gmail.com", true);
        Attempt next = loginAttempt();
        assertRedirect(callback(next, "renamed", null), "/?google=complete");
        HttpResponse<String> login = send(completion(next, REVISION, prepare(), null));
        assertThat(login.statusCode()).isEqualTo(200);
        assertThat(data(login).path("data").path("email").stringValue()).isEqualTo(address);
        assertThat(countUsers("changed-provider-address@gmail.com")).isZero();
    }

    @Test
    void externalConfirmationSurvivesRateLimitAndIsBoundToTheBrowserAndRevision() throws Exception {
        String address = "external-confirm@example.net";
        stubIdentity("external", "subject-two", address, false);
        signupMail.acceptEmail(address, InetAddress.getByName("127.0.0.1"), null);
        Attempt first = loginAttempt();
        assertRedirect(callback(first, "external", null), "/?google=complete");
        String issuance = prepare();
        HttpResponse<String> limited = send(completion(first, REVISION, issuance, null));
        assertThat(limited.statusCode()).isEqualTo(429);
        assertThat(limited.headers().firstValue("Retry-After")).isPresent();
        assertThat(limited.headers().allValues("Set-Cookie")).isEmpty();

        jdbc.update("DELETE FROM auth_request_limits WHERE scope = 'SIGNUP_EMAIL'");
        HttpResponse<String> accepted = send(completion(first, REVISION, issuance, null));
        assertThat(accepted.statusCode()).isEqualTo(202);
        assertThat(data(accepted).path("data").path("emailVerificationRequired").booleanValue()).isTrue();
        assertThat(countUsers(address)).isZero();
        String firstCookie = cookie(accepted, "yms_google_signup");
        assertThat(firstCookie).contains("Path=/api/auth/google", "Max-Age=1800", "Secure", "HttpOnly", "SameSite=Lax");
        String firstToken = googleLinks.poll(10, TimeUnit.SECONDS);
        assertThat(firstToken).isNotNull();

        jdbc.update("DELETE FROM auth_request_limits WHERE scope = 'SIGNUP_EMAIL'");
        Attempt retry = loginAttempt();
        assertRedirect(callback(retry, "external", null), "/?google=complete");
        String browser = cookiePair(firstCookie);
        HttpResponse<String> resent = send(completion(retry, REVISION, prepare(), browser));
        assertThat(resent.statusCode()).isEqualTo(202);
        assertThat(cookiePair(cookie(resent, "yms_google_signup"))).isEqualTo(browser);
        String secondToken = googleLinks.poll(10, TimeUnit.SECONDS);
        assertThat(secondToken).isNotNull().isNotEqualTo(firstToken);

        HttpResponse<String> foreign = confirm(firstToken, null, REVISION);
        assertThat(foreign.statusCode()).isEqualTo(400);
        assertThat(data(foreign).path("errorCode").stringValue()).isEqualTo("INVALID_SIGNUP_TOKEN");
        assertThat(confirm(firstToken, browser, OTHER_REVISION).statusCode()).isEqualTo(409);
        assertThat(countUsers(address)).isZero();

        HttpResponse<String> verified = confirm(firstToken, browser, REVISION);
        assertThat(verified.statusCode()).isEqualTo(201);
        assertThat(cookie(verified, "yms_session")).contains("Path=/api/auth");
        assertThat(cookie(verified, "yms_google_signup")).contains("Max-Age=0");
        assertThat(countUsers(address)).isEqualTo(1);
        assertThat(confirm(secondToken, browser, REVISION).statusCode()).isEqualTo(400);
    }

    @Test
    void existingAddressRequiresAnEmailSessionAndLinkRejectsAnAccountSwitch() throws Exception {
        String address = "already-owned@gmail.com";
        jdbc.update("INSERT INTO users (email, password_hash, name, created_at) VALUES (?, 'fixture-hash', 'Owner', NOW())",
                address);
        long userId = jdbc.queryForObject("SELECT user_id FROM users WHERE email = ?", Long.class, address);
        stubIdentity("link", "subject-three", address, true);
        Attempt anonymous = loginAttempt();
        assertRedirect(callback(anonymous, "link", null), "/?google=link_required");
        assertThat(send(completion(anonymous, REVISION, prepare(), null)).statusCode()).isEqualTo(400);

        SessionGrant original = sessions.issue(prepare(), sessions.captureReplacement(null), userId, "EMAIL_PASSWORD");
        SessionGrant another = sessions.issue(prepare(), sessions.captureReplacement(null), userId, "EMAIL_PASSWORD");
        Attempt switched = linkAttempt(original);
        assertRedirect(callback(switched, "link", "yms_session=" + another.browserCookie()),
                "/profile-setup?google=link_failed");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM google_identities WHERE user_id = ?", Integer.class, userId))
                .isZero();

        Attempt allowed = linkAttempt(original);
        HttpResponse<String> linked = callback(allowed, "link", "yms_session=" + original.browserCookie());
        assertRedirect(linked, "/profile-setup?google=linked");
        assertThat(linked.headers().allValues("Set-Cookie")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM google_identities WHERE user_id = ?", Integer.class, userId))
                .isEqualTo(1);
        Attempt repeated = linkAttempt(original);
        assertRedirect(callback(repeated, "link", "yms_session=" + original.browserCookie()),
                "/profile-setup?google=linked");
    }

    @Test
    void cancellingOrReplayingACallbackCannotIssueASession() throws Exception {
        Attempt attempt = loginAttempt();
        HttpResponse<String> cancelled = send(request("/callback?state=" + attempt.state() + "&error=access_denied")
                .header("Cookie", attempt.cookie()).GET().build());
        assertRedirect(cancelled, "/?google=cancelled");
        assertThat(cancelled.headers().allValues("Set-Cookie")).isEmpty();
        assertRedirect(callback(attempt, "replayed", null), "/?google=failed");
        assertThat(send(completion(attempt, REVISION, prepare(), null)).statusCode()).isEqualTo(400);
    }

    @Test
    void linkCancellationWrongEmailAndAlreadyLinkedSubjectPreserveTheOriginalSession() throws Exception {
        String address = "link-target@gmail.com";
        String other = "link-other@gmail.com";
        jdbc.update("INSERT INTO users (email, password_hash, name, created_at) VALUES (?, 'fixture-hash', 'Test', NOW())",
                address);
        long id = jdbc.queryForObject("SELECT user_id FROM users WHERE email = ?", Long.class, address);
        SessionGrant owner = sessions.issue(prepare(), sessions.captureReplacement(null), id, "EMAIL_PASSWORD");
        String cookie = "yms_session=" + owner.browserCookie();
        Attempt cancel = linkAttempt(owner);
        assertRedirect(send(request("/callback?state=" + cancel.state() + "&error=access_denied")
                .header("Cookie", cookies(cancel.cookie(), cookie)).GET().build()), "/profile-setup?google=link_cancelled");

        stubIdentity("other", "taken-subject", other, true);
        assertRedirect(callback(linkAttempt(owner), "other", cookie), "/profile-setup?google=link_failed");
        Attempt signup = loginAttempt();
        assertRedirect(callback(signup, "other", null), "/?google=complete");
        assertThat(send(completion(signup, REVISION, prepare(), null)).statusCode()).isEqualTo(200);
        stubIdentity("renamed-other", "taken-subject", address, true);
        assertRedirect(callback(linkAttempt(owner), "renamed-other", cookie), "/profile-setup?google=link_failed");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM google_identities WHERE user_id = ?", Integer.class, id))
                .isZero();
        assertThat(sessions.authenticateBearer("Bearer " + owner.accessToken()).userId()).isEqualTo(id);
    }

    @Test
    void invalidInvitationNumbersDoNotConsumeGoogleCompletion() throws Exception {
        stubIdentity("invalid-id", "invalid-id-subject", "id-check@gmail.com", true);
        Attempt attempt = loginAttempt();
        assertRedirect(callback(attempt, "invalid-id", null), "/?google=complete");
        String issuance = prepare();
        for (Object invalid : List.of(0, -1, "1", 1.5)) {
            HttpResponse<String> response = send(jsonPost("/complete",
                    Map.of("attemptId", attempt.id(), "invitationId", invalid), REVISION, issuance)
                    .header("Cookie", attempt.cookie()).build());
            assertThat(response.statusCode()).isEqualTo(400);
        }
        assertThat(send(completion(attempt, REVISION, issuance, null)).statusCode()).isEqualTo(200);
    }

    @Test
    void externalGoogleMailOnlyCarriesTheRecipientsPendingInvitation() throws Exception {
        String recipient = "invited-google@example.net";
        jdbc.update("INSERT INTO users (email, name, created_at) VALUES ('mail-owner@example.net', 'Owner', NOW())");
        jdbc.update("INSERT INTO workspaces (name, is_deleted, created_at) VALUES ('Google mail', FALSE, NOW())");
        long workspace = jdbc.queryForObject("SELECT workspace_id FROM workspaces WHERE name = 'Google mail'", Long.class);
        jdbc.update("""
                INSERT INTO workspace_members (workspace_id, user_id, workspace_role, status, joined_at, created_at)
                SELECT ?, user_id, 'OWNER', 'ACTIVE', NOW(), NOW() FROM users WHERE email = 'mail-owner@example.net'
                """, workspace);
        jdbc.update("""
                INSERT INTO workspace_invitations (workspace_id, email, invited_by_member_id, status, sent_at, expires_at)
                SELECT workspace_id, ?, workspace_member_id, 'PENDING', UTC_TIMESTAMP(), UTC_TIMESTAMP() + INTERVAL 1 DAY
                  FROM workspace_members
                 WHERE workspace_id = ?
                """, recipient, workspace);
        long id = jdbc.queryForObject("SELECT workspace_invitation_id FROM workspace_invitations WHERE workspace_id = ?",
                Long.class, workspace);
        for (String email : List.of(recipient, "uninvited-google@example.net")) {
            stubIdentity("external-mail", "subject-" + email, email, false);
            Attempt attempt = loginAttempt();
            assertRedirect(callback(attempt, "external-mail", null), "/?google=complete");
            HttpResponse<String> response = send(jsonPost("/complete",
                    Map.of("attemptId", attempt.id(), "invitationId", id), REVISION, prepare())
                    .header("Cookie", attempt.cookie()).build());
            assertThat(response.statusCode()).isEqualTo(202);
            String expected = email.equals(recipient) ? "?invitationId=" + id : "";
            assertThat(googleHtml.poll(10, TimeUnit.SECONDS))
                    .contains("href=\"" + ORIGIN + "/signup/google/confirm" + expected + "#token=");
            assertThat(countUsers(email)).isZero();
        }
    }

    private void stubIdentity(String code, String subject, String email, boolean trusted) {
        when(oidc.authenticate(any(), org.mockito.ArgumentMatchers.eq(code), anyString()))
                .thenReturn(new GoogleIdentity(ISSUER, subject, email, "테스터", trusted));
    }

    private Attempt loginAttempt() throws Exception {
        HttpResponse<String> response = send(request("/start").header("X-YMS-Auth-Revision", REVISION)
                .POST(HttpRequest.BodyPublishers.noBody()).build());
        assertThat(response.statusCode()).isEqualTo(200);
        return parseAttempt(response);
    }

    private Attempt linkAttempt(SessionGrant session) throws Exception {
        HttpResponse<String> response = send(request("/link").header("Authorization", "Bearer " + session.accessToken())
                .header("Cookie", "yms_session=" + session.browserCookie())
                .POST(HttpRequest.BodyPublishers.noBody()).build());
        assertThat(response.statusCode()).isEqualTo(200);
        return parseAttempt(response);
    }

    private Attempt parseAttempt(HttpResponse<String> response) {
        JsonNode data = data(response).path("data");
        String authUrl = data.path("authorizationUrl").stringValue();
        String state = java.util.Arrays.stream(URI.create(authUrl).getQuery().split("&"))
                .filter(pair -> pair.startsWith("state=")).findFirst().orElseThrow().substring(6);
        String attemptId = data.has("attemptId") ? data.get("attemptId").stringValue() : null;
        return new Attempt(cookiePair(cookie(response, "yms_google_attempt")), attemptId, state);
    }

    private HttpResponse<String> callback(Attempt attempt, String code, String sessionCookie) throws Exception {
        return send(request("/callback?state=" + attempt.state() + "&code=" + code)
                .header("Cookie", cookies(attempt.cookie(), sessionCookie)).GET().build());
    }

    private HttpRequest completion(Attempt attempt, String revision, String issuance, String signupCookie) {
        return jsonPost("/complete", Map.of("attemptId", attempt.id()), revision, issuance)
                .header("Cookie", cookies(attempt.cookie(), signupCookie)).build();
    }

    private HttpResponse<String> confirm(String token, String browser, String revision) throws Exception {
        HttpRequest.Builder request = jsonPost("/confirm-email", Map.of("token", token), revision, prepare());
        if (browser != null) {
            request.header("Cookie", browser);
        }
        return send(request.build());
    }

    private HttpRequest.Builder jsonPost(String route, Map<String, ?> body, String revision, String issuance) {
        return request(route).header("X-YMS-Auth-Revision", revision).header("X-YMS-Session-Issuance", issuance)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
    }

    private HttpRequest.Builder request(String route) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/auth/google" + route))
                .timeout(Duration.ofSeconds(10)).header("Origin", ORIGIN);
    }

    private HttpResponse<String> send(HttpRequest request) throws Exception {
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private String prepare() {
        return issuances.prepare(InetAddress.getLoopbackAddress());
    }

    private int countUsers(String email) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE email = ?", Integer.class, email);
    }

    private JsonNode data(HttpResponse<String> response) {
        return json.readTree(response.body());
    }

    private static void assertRedirect(HttpResponse<String> response, String location) {
        assertThat(response.statusCode()).isEqualTo(303);
        assertThat(response.headers().firstValue("Location")).hasValue(location);
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        assertThat(response.body()).isEmpty();
    }

    private static String cookie(HttpResponse<String> response, String name) {
        return response.headers().allValues("Set-Cookie").stream()
                .filter(value -> value.startsWith(name + "=")).findFirst().orElseThrow();
    }

    private static String cookiePair(String setCookie) {
        return setCookie.substring(0, setCookie.indexOf(';'));
    }

    private static String cookies(String first, String second) {
        return second == null ? first : first + "; " + second;
    }

    private record Attempt(String cookie, String id, String state) {
    }
}
