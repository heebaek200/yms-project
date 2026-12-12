package com.yms;

import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.realtime.StompReplies;
import com.yms._core.security.ResourceAccessGuard;
import com.yms.auth.service.AuthRateLimitService;
import com.yms.auth.service.AuthRateLimitService.AuthAttemptResult;
import com.yms.auth.service.SessionGrant;
import com.yms.auth.service.SessionIssuanceService;
import com.yms.auth.service.SessionService;
import com.yms.auth.service.SessionService.ReplacementContext;
import com.yms.auth.service.SignupTokenService;
import jakarta.persistence.EntityManagerFactory;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletResponse;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.testcontainers.mysql.MySQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(MysqlFoundationTest.Database.class)
@Sql(scripts = "/db/fixtures/foundation.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@ExtendWith(OutputCaptureExtension.class)
class MysqlFoundationTest {

    @Autowired
    private Flyway flyway;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private SessionService sessions;

    @Autowired
    private SessionIssuanceService issuances;

    @Autowired
    private ResourceAccessGuard access;

    @Autowired
    private SignupTokenService signup;

    @Autowired
    private AuthRateLimitService limits;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private StompReplies replies;

    @LocalServerPort
    private int port;

    @Test
    void migrationCoversEntityMappingsAndCanRunAgain() {
        assertThat(flyway.info().applied()).isNotEmpty();
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        Integer tableCount = jdbc.queryForObject("""
                SELECT COUNT(*)
                  FROM information_schema.tables
                 WHERE table_schema = DATABASE()
                   AND table_type = 'BASE TABLE'
                   AND table_name <> 'flyway_schema_history'
                """, Integer.class);
        assertThat(entityManagerFactory.getMetamodel().getEntities()).hasSize(tableCount);
    }

    @Test
    void fixturesAreIsolatedFromMigrations() {
        Integer members = jdbc.queryForObject(
                "SELECT COUNT(*) FROM workspace_members WHERE workspace_id = 201", Integer.class);
        assertThat(members).isEqualTo(2);
    }

    @Test
    void restrictsWorkspaceAndProjectAccessToTheirActiveMembers() {
        assertThat(access.requireWorkspaceMembership(101L, 201L)).isEqualTo("OWNER");
        assertThat(access.requireWorkspaceMembership(102L, 201L)).isEqualTo("MEMBER");
        access.requireProjectRead(102L, 501L);
        assertThat(access.requireChatParticipation(102L, 501L)).isEqualTo(201L);
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> access.requireWorkspaceMembership(103L, 201L))
                .satisfies(error -> assertThat(error.code()).isEqualTo(ApiErrorCode.FORBIDDEN_WORKSPACE_ACCESS));
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> access.requireProjectRead(103L, 501L))
                .satisfies(error -> assertThat(error.code()).isEqualTo(ApiErrorCode.PROJECT_NOT_FOUND));
    }

    @Test
    void reissuedSignupLinksRemainUsableUntilConsumptionButExpiredLinksFail() {
        String email = "signup-reissue@example.test";
        String first = signup.issueEmail(email);
        String reissued = signup.issueEmail(email);
        assertThat(first).isNotEqualTo(reissued);
        assertThat(signup.require(first, null).normalizedEmail()).isEqualTo(email);
        assertThat(signup.require(reissued, null).normalizedEmail()).isEqualTo(email);

        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            assertThat(signup.lock(reissued, null).normalizedEmail()).isEqualTo(email);
            signup.consumeAddress(email);
        });
        assertInvalidSignupLink(first);
        assertInvalidSignupLink(reissued);

        String expiredEmail = "signup-expired@example.test";
        String expired = signup.issueEmail(expiredEmail);
        jdbc.update("""
                UPDATE signup_tokens
                   SET created_at = TIMESTAMPADD(SECOND, -1801, CURRENT_TIMESTAMP)
                     , expires_at = TIMESTAMPADD(SECOND, -1, CURRENT_TIMESTAMP)
                 WHERE email = ?
                """, expiredEmail);
        assertInvalidSignupLink(expired);
    }

    @Test
    void limitsResendsAndPersistsCredentialFailuresEvenAfterASuccess() {
        InetAddress source = InetAddress.getLoopbackAddress();
        TransactionTemplate transaction = new TransactionTemplate(transactions);
        String email = "signup-limit@example.test";
        transaction.executeWithoutResult(status -> limits.reserveSignupMail(email, source));
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> transaction.executeWithoutResult(status -> limits.reserveSignupMail(email, source)))
                .satisfies(error -> {
                    assertThat(error.code()).isEqualTo(ApiErrorCode.AUTH_RATE_LIMITED);
                    assertThat(error.retryAfterSeconds()).isBetween(1L, 60L);
                });

        for (int failure = 0; failure < 4; failure++) {
            assertInvalidCredential(email, source);
        }
        assertThat(limits.evaluateLogin(email, source, () -> AuthAttemptResult.accepted("ok"))).isEqualTo("ok");
        assertInvalidCredential(email, source);
        AtomicBoolean evaluated = new AtomicBoolean(false);
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> limits.evaluateLogin(email, source, () -> {
                    evaluated.set(true);
                    return AuthAttemptResult.accepted("unreachable");
                }))
                .satisfies(error -> assertThat(error.code()).isEqualTo(ApiErrorCode.AUTH_RATE_LIMITED));
        assertThat(evaluated).isFalse();
    }

    private void assertInvalidSignupLink(String link) {
        assertThatExceptionOfType(ApiException.class).isThrownBy(() -> signup.require(link, null))
                .satisfies(error -> assertThat(error.code()).isEqualTo(ApiErrorCode.INVALID_SIGNUP_TOKEN));
    }

    private void assertInvalidCredential(String email, InetAddress source) {
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> limits.evaluateLogin(email, source, AuthAttemptResult::rejected))
                .satisfies(error -> assertThat(error.code()).isEqualTo(ApiErrorCode.INVALID_CREDENTIALS));
    }

    @Test
    void localSeedCanRunTwiceWithoutDuplicatingRows() {
        ResourceDatabasePopulator localSeed = new ResourceDatabasePopulator(
                new ClassPathResource("db/seed/local.sql"));
        localSeed.setSqlScriptEncoding("UTF-8");
        localSeed.execute(jdbc.getDataSource());
        Long firstCount = jdbc.queryForObject("SELECT COUNT(*) FROM users", Long.class);
        localSeed.execute(jdbc.getDataSource());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users", Long.class)).isEqualTo(firstCount);
    }

    @Test
    void readinessIncludesDatabaseAndSecurityProtectsApi() throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> readiness = get(client, "/actuator/health/readiness");
            assertThat(readiness.statusCode()).isEqualTo(200);
            assertThat(readiness.body()).contains("\"status\":\"UP\"");

            HttpResponse<String> anonymous = get(client, "/api/workspaces");
            assertThat(anonymous.statusCode()).isEqualTo(401);
            assertThat(anonymous.body()).contains("\"errorCode\":\"UNAUTHORIZED_SESSION\"");
        }
    }

    @Test
    void sessionResolutionHandlesBothCommitOrdersAndPreservesOtherSessions() {
        String cancelled = issuances.prepare(InetAddress.getLoopbackAddress());
        issuances.resolve(cancelled, null);
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> sessions.issue(cancelled, sessions.captureReplacement(null),
                        101L, "EMAIL_PASSWORD"))
                .satisfies(error -> assertThat(error.code()).isEqualTo(ApiErrorCode.AUTH_SESSION_CHANGED));

        String first = issuances.prepare(InetAddress.getLoopbackAddress());
        SessionGrant older = sessions.issue(first, sessions.captureReplacement(null), 101L, "EMAIL_PASSWORD");
        SessionGrant current = issueFor(102L);
        issuances.resolve(first, current.browserCookie());
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> sessions.restore(older.browserCookie(), older.sessionContext()))
                .satisfies(error -> assertThat(error.code()).isEqualTo(ApiErrorCode.UNAUTHORIZED_SESSION));
        assertThat(sessions.restore(current.browserCookie(), current.sessionContext()).userId()).isEqualTo(102L);
    }

    @Test
    void staleLogoutCannotAffectTheNewSessionAndItsRevokedCookieAllowsLogin() {
        SessionGrant stale = issueFor(101L);
        SessionGrant current = issueFor(102L);
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> sessions.logout(current.browserCookie(), stale.sessionContext()))
                .satisfies(error -> assertThat(error.code()).isEqualTo(ApiErrorCode.AUTH_SESSION_CHANGED));
        assertThat(sessions.restore(current.browserCookie(), current.sessionContext()).userId()).isEqualTo(102L);

        sessions.logout(current.browserCookie(), current.sessionContext());
        sessions.logout(current.browserCookie(), current.sessionContext());
        SessionGrant replacement = sessions.issue(
                issuances.prepare(InetAddress.getLoopbackAddress()), sessions.captureReplacement(current.browserCookie()),
                101L, "EMAIL_PASSWORD");
        assertThat(replacement.userId()).isEqualTo(101L);
    }

    @Test
    void replacementRejectsRevocationDuringVerificationButAllowsAnAlreadyRevokedCookie() {
        SessionGrant previous = issueFor(101L);
        String issuance = issuances.prepare(InetAddress.getLoopbackAddress());
        ReplacementContext captured = sessions.captureReplacement(previous.browserCookie());
        sessions.logout(previous.browserCookie(), previous.sessionContext());

        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> sessions.issue(issuance, captured, 102L, "EMAIL_PASSWORD"))
                .satisfies(error -> assertThat(error.code()).isEqualTo(ApiErrorCode.AUTH_SESSION_CHANGED));

        ReplacementContext fresh = sessions.captureReplacement(previous.browserCookie());
        assertThat(sessions.issue(issuance, fresh, 102L, "EMAIL_PASSWORD").userId()).isEqualTo(102L);
    }

    @Test
    void replacementRejectsExpiryDuringVerification() {
        SessionGrant previous = issueFor(101L);
        long sessionId = sessions.authenticateBearer("Bearer " + previous.accessToken()).sessionId();
        String issuance = issuances.prepare(InetAddress.getLoopbackAddress());
        ReplacementContext captured = sessions.captureReplacement(previous.browserCookie());
        jdbc.update("""
                UPDATE auth_sessions
                   SET created_at = TIMESTAMPADD(HOUR, -9, CURRENT_TIMESTAMP)
                     , last_activity_at = TIMESTAMPADD(HOUR, -9, CURRENT_TIMESTAMP)
                 WHERE auth_session_id = ?
                """, sessionId);
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> sessions.issue(issuance, captured, 102L, "EMAIL_PASSWORD"))
                .satisfies(error -> assertThat(error.code()).isEqualTo(ApiErrorCode.AUTH_SESSION_CHANGED));
    }

    @Test
    void enforcesCurrentPolicyBeforeProtectedRoutesAndReturnsCommonNotFound() throws Exception {
        SessionGrant outsider = issueFor(103L);
        jdbc.update("INSERT INTO user_policy_consents (user_id, policy_version, accepted_at)"
                + " VALUES (103, 'older-v1', CURRENT_TIMESTAMP(3))");
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> required = authenticatedGet(client, "/api/spear-probe", outsider);
            assertThat(required.statusCode()).isEqualTo(403);
            assertThat(required.body()).contains("\"errorCode\":\"POLICY_CONSENT_REQUIRED\"");

            jdbc.update("INSERT INTO user_policy_consents (user_id, policy_version, accepted_at)"
                    + " VALUES (103, 'test-v1', CURRENT_TIMESTAMP(3))");
            assertThat(authenticatedGet(client, "/api/spear-probe", outsider).statusCode()).isEqualTo(200);
            HttpResponse<String> missing = authenticatedGet(client, "/api/spear-no-such-route", outsider);
            assertThat(missing.statusCode()).isEqualTo(404);
            assertThat(missing.body()).contains("\"errorCode\":\"RESOURCE_NOT_FOUND\"");
        }
    }

    @Test
    void returnsJsonForMissingRoutesAndKnownErrorsEvenWhenHtmlIsRequested() throws Exception {
        jdbc.update("INSERT INTO users (user_id, email, name, created_at)"
                + " VALUES (106, 'api-errors@example.test', 'API errors', CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO user_policy_consents (user_id, policy_version, accepted_at)"
                + " VALUES (106, 'test-v1', CURRENT_TIMESTAMP(3))");
        SessionGrant session = issueFor(106L);

        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> missing = getRequestingHtml(client, "/api/spear-no-such-route", session);
            assertApiError(missing, ApiErrorCode.RESOURCE_NOT_FOUND);

            HttpResponse<String> rejected = getRequestingHtml(client, "/api/spear-known-error", session);
            assertApiError(rejected, ApiErrorCode.AUTH_RATE_LIMITED);
            assertThat(rejected.headers().firstValue("Retry-After")).hasValue("17");
        }
    }

    @Test
    void respondsWithTheCommon500EnvelopeForMvcAndFilterFailures() throws Exception {
        jdbc.update("INSERT INTO users (user_id, email, name, created_at)"
                + " VALUES (104, 'error-probe@example.test', 'API probe', CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO user_policy_consents (user_id, policy_version, accepted_at)"
                + " VALUES (104, 'test-v1', CURRENT_TIMESTAMP(3))");
        SessionGrant session = issueFor(104L);
        try (HttpClient client = HttpClient.newHttpClient()) {
            for (String path : List.of("/api/spear-controller-failure", "/api/spear-filter-failure")) {
                HttpResponse<String> failure = getRequestingHtml(client, path, session);
                assertApiError(failure, ApiErrorCode.INTERNAL_SERVER_ERROR);
                assertThat(failure.headers().firstValue("Set-Cookie")).isEmpty();
                assertThat(failure.headers().firstValue("Content-Encoding")).isEmpty();
                assertThat(failure.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
                assertThat(failure.body()).doesNotContain("probe implementation detail");
            }
        }
    }

    @Test
    void stompRequiresConsentAndConfirmsTheControlSubscription(CapturedOutput output) throws Exception {
        SessionGrant withoutConsent = issueFor(101L);
        SessionGrant withConsent = issueFor(102L);
        jdbc.update("INSERT INTO user_policy_consents (user_id, policy_version, accepted_at)"
                + " VALUES (102, 'test-v1', CURRENT_TIMESTAMP(3))");
        try (HttpClient client = HttpClient.newHttpClient()) {
            StompFrames deniedFrames = new StompFrames();
            WebSocket denied = webSocket(client, deniedFrames);
            try {
                connect(denied, withoutConsent);
                assertThat(deniedFrames.next()).startsWith("ERROR").contains("POLICY_CONSENT_REQUIRED");
            } finally {
                denied.abort();
            }

            StompFrames acceptedFrames = new StompFrames();
            WebSocket accepted = webSocket(client, acceptedFrames);
            try {
                connect(accepted, withConsent);
                assertThat(acceptedFrames.next()).startsWith("CONNECTED");
                String subscriptionId = "739d06bc-46aa-4018-92e5-d071167aadfe";
                subscribe(accepted, subscriptionId, "/user/queue/subscription-status");
                assertThat(acceptedFrames.next()).startsWith("MESSAGE").contains("READY", subscriptionId);

                StompFrames otherFrames = new StompFrames();
                WebSocket otherTab = webSocket(client, otherFrames);
                try {
                    connect(otherTab, withConsent);
                    assertThat(otherFrames.next()).startsWith("CONNECTED");
                    subscribe(otherTab, subscriptionId, "/user/queue/subscription-status");
                    assertThat(otherFrames.next()).contains("READY", subscriptionId);

                    String notificationId = "739d06bc-46aa-4018-92e5-d071167aadff";
                    subscribe(accepted, notificationId, "/user/queue/notifications");
                    assertThat(acceptedFrames.next()).contains("READY", notificationId);
                    assertThat(otherFrames.received.poll(500, TimeUnit.MILLISECONDS)).isNull();
                } finally {
                    otherTab.abort();
                }
            } finally {
                accepted.abort();
            }
        }
        assertThat(output.getAll()).doesNotContain(withoutConsent.accessToken(), withConsent.accessToken());
    }

    @Test
    void workspaceFilteredStompFrameDoesNotBlockLaterNotificationsOnTheSameConnection() throws Exception {
        jdbc.update("""
                INSERT INTO users (user_id, email, name, created_at)
                VALUES (107, 'stomp-order@example.test', 'STOMP order', CURRENT_TIMESTAMP)
                """);
        jdbc.update("""
                INSERT INTO user_policy_consents (user_id, policy_version, accepted_at)
                VALUES (107, 'test-v1', CURRENT_TIMESTAMP(3))
                """);
        jdbc.update("""
                INSERT INTO workspaces (workspace_id, name, is_deleted, created_at)
                VALUES (202, 'First STOMP workspace', FALSE, CURRENT_TIMESTAMP)
                     , (203, 'Second STOMP workspace', FALSE, CURRENT_TIMESTAMP)
                """);
        jdbc.update("""
                INSERT INTO workspace_members (
                    workspace_member_id, workspace_id, user_id, workspace_role, status, joined_at, created_at
                ) VALUES (303, 202, 107, 'OWNER', 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                       , (304, 203, 107, 'OWNER', 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """);
        jdbc.update("""
                INSERT INTO channels (channel_id, workspace_id, name, integration_status, is_active, created_at)
                VALUES (402, 202, 'STOMP test channel', 'MANUAL', TRUE, CURRENT_TIMESTAMP)
                """);
        jdbc.update("""
                INSERT INTO video_projects (
                    project_id, workspace_id, channel_id, owner_member_id, title, default_video_type, status
                  , created_by_member_id, created_at, updated_at
                ) VALUES (502, 202, 402, 303, 'STOMP test project', 'LONG', 'EDITING', 303
                        , CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """);
        jdbc.update("""
                INSERT INTO project_members (
                    project_member_id, project_id, workspace_member_id, permission_level, is_active, joined_at
                ) VALUES (603, 502, 303, 'EDIT', TRUE, CURRENT_TIMESTAMP)
                """);
        SessionGrant session = issueFor(107L);
        StompFrames firstFrames = new StompFrames();
        StompFrames secondFrames = new StompFrames();

        try (HttpClient client = HttpClient.newHttpClient()) {
            WebSocket firstTab = webSocket(client, firstFrames);
            try {
                WebSocket secondTab = webSocket(client, secondFrames);
                try {
                    connectRoomTab(firstTab, firstFrames, session, 202L);
                    connectRoomTab(secondTab, secondFrames, session, 203L);
                    String notificationId = "739d06bc-46aa-4018-92e5-d071167aadff";
                    subscribe(secondTab, notificationId, "/user/queue/notifications");
                    assertThat(secondFrames.next()).contains("READY", notificationId);

                    long userId = session.userId();
                    replies.sendToUser(userId, "/user/queue/chat-room-updates", Map.of(
                            "type", "ROOM_UPDATED", "workspaceId", 202, "projectId", 502, "room", Map.of()));
                    replies.sendToUser(userId, "/user/queue/notifications", Map.of("subject", "first-notice"));
                    replies.sendToUser(userId, "/user/queue/notifications", Map.of("subject", "second-notice"));

                    assertThat(firstFrames.next()).startsWith("MESSAGE").contains("ROOM_UPDATED");
                    assertThat(secondFrames.next()).as("first notification after a filtered frame on the same tab")
                            .startsWith("MESSAGE").contains(notificationId, "first-notice").doesNotContain("ROOM_UPDATED");
                    assertThat(secondFrames.next()).startsWith("MESSAGE").contains(notificationId, "second-notice");
                    assertThat(secondFrames.received).isEmpty();
                } finally {
                    secondTab.abort();
                }
            } finally {
                firstTab.abort();
            }
        }
    }

    private static void connectRoomTab(WebSocket socket, StompFrames frames, SessionGrant session, long workspaceId)
            throws Exception {
        connect(socket, session);
        assertThat(frames.next()).startsWith("CONNECTED");
        String controlId = "739d06bc-46aa-4018-92e5-d071167aadfe";
        subscribe(socket, controlId, "/user/queue/subscription-status");
        assertThat(frames.next()).contains("READY", controlId);
        String roomUpdatesId = "7d3569ea-af02-4546-b9b1-ada07183b468";
        socket.sendText("SUBSCRIBE\nid:" + roomUpdatesId + "\ndestination:/user/queue/chat-room-updates\nworkspaceId:"
                + workspaceId + "\n\n\0", true).get(5, TimeUnit.SECONDS);
        assertThat(frames.next()).contains("READY", roomUpdatesId);
    }

    private SessionGrant issueFor(long userId) {
        return sessions.issue(issuances.prepare(InetAddress.getLoopbackAddress()), sessions.captureReplacement(null),
                userId, "EMAIL_PASSWORD");
    }

    private HttpResponse<String> get(HttpClient client, String path) throws Exception {
        return client.send(request(path).build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> authenticatedGet(HttpClient client, String path, SessionGrant session)
            throws Exception {
        HttpRequest request = request(path).header("Authorization", "Bearer " + session.accessToken()).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> getRequestingHtml(HttpClient client, String path, SessionGrant session)
            throws Exception {
        HttpRequest request = request(path).header("Authorization", "Bearer " + session.accessToken())
                .header("Accept", "text/html").build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static void assertApiError(HttpResponse<String> response, ApiErrorCode code) {
        assertThat(response.statusCode()).isEqualTo(code.status().value());
        assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("application/json");
        assertThat(response.body()).contains("\"success\":false", "\"errorCode\":\"" + code.name() + "\"",
                "\"errors\":null");
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(10));
    }

    private WebSocket webSocket(HttpClient client, StompFrames listener) throws Exception {
        return client.newWebSocketBuilder().header("Origin", "http://localhost:5173").subprotocols("v12.stomp")
                .buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws"), listener).get(5, TimeUnit.SECONDS);
    }

    private static void connect(WebSocket socket, SessionGrant grant) throws Exception {
        socket.sendText("CONNECT\naccept-version:1.2\nhost:localhost\nheart-beat:0,0\nAuthorization:Bearer "
                + grant.accessToken() + "\n\n\0", true).get(5, TimeUnit.SECONDS);
    }

    private static void subscribe(WebSocket socket, String id, String destination) throws Exception {
        socket.sendText("SUBSCRIBE\nid:" + id + "\ndestination:" + destination + "\n\n\0", true)
                .get(5, TimeUnit.SECONDS);
    }

    private static final class StompFrames implements WebSocket.Listener {
        private final BlockingQueue<String> received = new LinkedBlockingQueue<>();
        private final StringBuilder pending = new StringBuilder();

        @Override
        public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
            accept(data);
            socket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onBinary(WebSocket socket, ByteBuffer data, boolean last) {
            accept(StandardCharsets.UTF_8.decode(data));
            socket.request(1);
            return null;
        }

        private void accept(CharSequence data) {
            pending.append(data);
            for (int delimiter = pending.indexOf("\0"); delimiter >= 0; delimiter = pending.indexOf("\0")) {
                received.add(pending.substring(0, delimiter).stripLeading());
                pending.delete(0, delimiter + 1);
            }
        }

        String next() throws InterruptedException {
            return received.poll(10, TimeUnit.SECONDS);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Database {

        @Bean
        @ServiceConnection
        MySQLContainer mysql() {
            return new MySQLContainer("mysql:8.4").withDatabaseName("yms_test");
        }

        @Bean
        ProbeController spearProbe() {
            return new ProbeController();
        }

        @Bean
        FilterRegistrationBean<Filter> failingProbeFilter() {
            FilterRegistrationBean<Filter> filter = new FilterRegistrationBean<>((request, response, chain) -> {
                setProbeHeaders((HttpServletResponse) response);
                throw new ServletException("probe implementation detail");
            });
            filter.setDispatcherTypes(DispatcherType.REQUEST);
            filter.addUrlPatterns("/api/spear-filter-failure");
            return filter;
        }
    }

    private static void setProbeHeaders(HttpServletResponse response) {
        response.setHeader("Set-Cookie", "yms_session=uncommitted-probe; Path=/api/auth");
        response.setHeader("Content-Encoding", "gzip");
        response.setHeader("X-Content-Type-Options", "nosniff");
    }

    @RestController
    static class ProbeController {

        @GetMapping("/api/spear-probe")
        String probe() {
            return "working";
        }

        @GetMapping("/api/spear-known-error")
        String knownError() {
            throw new ApiException(ApiErrorCode.AUTH_RATE_LIMITED, Duration.ofSeconds(17));
        }

        @GetMapping("/api/spear-controller-failure")
        String failingProbe(HttpServletResponse response) {
            setProbeHeaders(response);
            throw new IllegalStateException("probe implementation detail");
        }
    }
}
