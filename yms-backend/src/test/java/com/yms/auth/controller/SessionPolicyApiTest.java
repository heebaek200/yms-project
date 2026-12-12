package com.yms.auth.controller;

import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.security.PolicyConsentService;
import com.yms._core.security.YmsPrincipal;
import com.yms.auth.service.SessionGrant;
import com.yms.auth.service.SessionIssuanceService;
import com.yms.auth.service.SessionService;
import com.yms.auth.service.SessionService.ReplacementContext;
import com.yms.support.MysqlTestConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(MysqlTestConfiguration.class)
class SessionPolicyApiTest {
    private static final String ORIGIN = "http://localhost:5173";
    private static final String ISSUANCE = "X-YMS-Session-Issuance";
    private static final String CONTEXT = "X-YMS-Session-Context";
    private static final String CURRENT_POLICY = "{\"policyVersion\":\"test-v1\"}";

    @Autowired
    private SessionService sessions;

    @Autowired
    private SessionIssuanceService issuances;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PolicyConsentService consent;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private JsonMapper mapper;

    @LocalServerPort
    private int port;

    @Test
    void requiresValidOriginAndKeepsAnAbortedIssuanceFromCreatingASession() throws Exception {
        long userId = 8201L;
        addUser(userId);
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpRequest missingOrigin = request("/session-issuance").POST(HttpRequest.BodyPublishers.noBody()).build();
            assertError(send(client, missingOrigin), ApiErrorCode.INVALID_AUTH_ORIGIN);

            HttpResponse<String> prepared = send(client, post("/session-issuance").build());
            assertThat(prepared.statusCode()).isEqualTo(201);
            assertNoStoredSession(prepared);
            String token = data(prepared).path("issuanceToken").stringValue();
            assertThat(token).matches("[A-Za-z0-9_-]{43}");

            assertError(send(client, post("/session-issuance/resolve").build()), ApiErrorCode.INVALID_INPUT_VALUE);
            HttpRequest resolve = post("/session-issuance/resolve").header(ISSUANCE, token).build();
            HttpResponse<String> first = send(client, resolve);
            assertThat(first.statusCode()).isEqualTo(204);
            assertThat(first.body()).isEmpty();
            assertNoStoredSession(first);
            assertThat(send(client, resolve).statusCode()).isEqualTo(204);
            assertThatExceptionOfType(ApiException.class)
                    .isThrownBy(() -> sessions.issue(token, sessions.captureReplacement(null), userId, "EMAIL_PASSWORD"))
                    .satisfies(failure -> assertThat(failure.code()).isEqualTo(ApiErrorCode.AUTH_SESSION_CHANGED));
        }
    }

    @Test
    void restoresSameSessionAndRejectsLogoutWithAnOldTabsContext() throws Exception {
        long userId = 8202L;
        addUser(userId);
        SessionGrant oldTab = issue(userId);
        SessionGrant browser = issue(userId);

        try (HttpClient client = HttpClient.newHttpClient()) {
            assertError(send(client, post("/session").build()), ApiErrorCode.UNAUTHORIZED_SESSION);
            HttpResponse<String> restored = send(client, post("/session").header("Cookie", cookie(browser)).build());
            assertThat(restored.statusCode()).isEqualTo(200);
            assertNoStoredSession(restored);
            assertThat(data(restored).path("sessionContext").stringValue()).isEqualTo(browser.sessionContext());
            assertThat(data(restored).path("accessToken").stringValue()).matches("[A-Za-z0-9_-]{43}")
                    .isNotEqualTo(browser.accessToken());
            assertThat(data(restored).path("tokenType").stringValue()).isEqualTo("Bearer");

            HttpRequest staleRestore = post("/session").header("Cookie", cookie(browser))
                    .header(CONTEXT, oldTab.sessionContext()).build();
            assertError(send(client, staleRestore), ApiErrorCode.AUTH_SESSION_CHANGED);
            HttpRequest missingContext = post("/logout").header("Cookie", cookie(browser)).build();
            assertError(send(client, missingContext), ApiErrorCode.INVALID_INPUT_VALUE);
            HttpRequest staleLogout = post("/logout").header("Cookie", cookie(browser))
                    .header(CONTEXT, oldTab.sessionContext()).build();
            HttpResponse<String> stale = send(client, staleLogout);
            assertError(stale, ApiErrorCode.AUTH_SESSION_CHANGED);
            assertNoStoredSession(stale);
            assertThat(send(client, post("/session").header("Cookie", cookie(browser)).build()).statusCode())
                    .isEqualTo(200);

            HttpRequest logout = post("/logout").header("Cookie", cookie(browser))
                    .header(CONTEXT, browser.sessionContext()).build();
            HttpResponse<String> loggedOut = send(client, logout);
            assertThat(loggedOut.statusCode()).isEqualTo(204);
            assertNoStoredSession(loggedOut);
            assertThat(send(client, logout).statusCode()).isEqualTo(204);
            assertError(send(client, post("/session").header("Cookie", cookie(browser)).build()),
                    ApiErrorCode.UNAUTHORIZED_SESSION);
            assertThat(send(client, post("/session").header("Cookie", cookie(oldTab)).build()).statusCode())
                    .isEqualTo(200);
        }
    }

    @Test
    void requiresBearerAndCookieFromSameSessionAndStoresFirstPolicyAcceptanceAcrossTabs() throws Exception {
        long userId = 8203L;
        addUser(userId);
        SessionGrant firstSession = issue(userId);
        SessionGrant otherSession = issue(userId);

        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> policy = send(client, request("/policy").GET().build());
            assertThat(policy.statusCode()).isEqualTo(200);
            assertNoStoredSession(policy);
            assertThat(data(policy).path("policyVersion").stringValue()).isEqualTo("test-v1");
            assertThat(data(policy).path("termsPath").stringValue()).isEqualTo("/terms");
            assertThat(data(policy).path("privacyPath").stringValue()).isEqualTo("/privacy");

            assertError(send(client, accept(firstSession, otherSession, CURRENT_POLICY)),
                    ApiErrorCode.UNAUTHORIZED_SESSION);
            assertError(send(client, accept(firstSession, firstSession, "{\"policyVersion\":123}")),
                    ApiErrorCode.INVALID_INPUT_VALUE);
            assertError(send(client, accept(firstSession, firstSession, "{\"policyVersion\":\"-invalid\"}")),
                    ApiErrorCode.INVALID_INPUT_VALUE);
            assertError(send(client, accept(firstSession, firstSession, "{\"policyVersion\":\"previous-v1\"}")),
                    ApiErrorCode.POLICY_VERSION_CHANGED);
            assertThat(consentCount(userId)).isZero();

            CompletableFuture<HttpResponse<String>> first = client.sendAsync(
                    accept(firstSession, firstSession, CURRENT_POLICY), HttpResponse.BodyHandlers.ofString());
            CompletableFuture<HttpResponse<String>> second = client.sendAsync(
                    accept(otherSession, otherSession, CURRENT_POLICY), HttpResponse.BodyHandlers.ofString());
            HttpResponse<String> firstResponse = first.get(10, TimeUnit.SECONDS);
            HttpResponse<String> secondResponse = second.get(10, TimeUnit.SECONDS);
            assertThat(firstResponse.statusCode()).isEqualTo(200);
            assertThat(secondResponse.statusCode()).isEqualTo(200);
            assertNoStoredSession(firstResponse);
            assertNoStoredSession(secondResponse);
            String acceptedAt = data(firstResponse).path("acceptedAt").stringValue();
            assertThat(Instant.parse(acceptedAt)).isBeforeOrEqualTo(Instant.now());
            assertThat(data(secondResponse).path("acceptedAt").stringValue()).isEqualTo(acceptedAt);
            assertThat(consentCount(userId)).isEqualTo(1);
        }
    }

    @Test
    void sameAccountSessionReplacementWaitsForPolicyBeforeLockingOldSession() throws Exception {
        long userId = 8204L;
        addUser(userId);
        SessionGrant current = issue(userId);
        YmsPrincipal principal = sessions.authenticateBearer("Bearer " + current.accessToken());
        ReplacementContext context = sessions.captureReplacement(current.browserCookie());
        String nextIssuance = issuances.prepare(InetAddress.getByName("192.0.2.82"));
        TransactionTemplate transaction = new TransactionTemplate(transactions);
        CountDownLatch userLocked = new CountDownLatch(1);
        CountDownLatch issuanceLocked = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            Future<SessionGrant> replacement = executor.submit(() -> {
                await(userLocked);
                return transaction.execute(status -> {
                    sessions.requireOpenIssuance(nextIssuance);
                    issuanceLocked.countDown();
                    return sessions.issue(nextIssuance, context, userId, "EMAIL_PASSWORD");
                });
            });
            Instant acceptedAt = transaction.execute(status -> {
                // 동의 쓰기의 첫 잠금을 먼저 얻은 상태에서 같은 브라우저의 세션 교체를 진입시킨다.
                assertThat(jdbc.queryForObject("SELECT user_id FROM users WHERE user_id = ? FOR UPDATE", Long.class,
                        userId)).isEqualTo(userId);
                userLocked.countDown();
                await(issuanceLocked);
                assertThatExceptionOfType(TimeoutException.class)
                        .isThrownBy(() -> replacement.get(250, TimeUnit.MILLISECONDS));
                return consent.acceptCurrent(principal, current.browserCookie(), "test-v1");
            });
            assertThat(acceptedAt).isNotNull();
            SessionGrant next = replacement.get(10, TimeUnit.SECONDS);
            assertThat(sessions.authenticateBearer("Bearer " + next.accessToken()).userId()).isEqualTo(userId);
            assertThat(sessions.isCurrent(principal)).isFalse();
        }
    }

    private void addUser(long userId) {
        jdbc.update("INSERT INTO users (user_id, email, name, created_at) VALUES (?, ?, ?, CURRENT_TIMESTAMP)",
                userId, "policy-" + userId + "@example.test", "Session user");
    }

    private SessionGrant issue(long userId) throws Exception {
        String token = issuances.prepare(InetAddress.getByName("192.0.2.82"));
        return sessions.issue(token, sessions.captureReplacement(null), userId, "EMAIL_PASSWORD");
    }

    private Integer consentCount(long userId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM user_policy_consents WHERE user_id = ?", Integer.class, userId);
    }

    private HttpRequest accept(SessionGrant bearer, SessionGrant cookieSession, String body) {
        return post("/policy/accept").header("Authorization", "Bearer " + bearer.accessToken())
                .header("Cookie", cookie(cookieSession)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private HttpRequest.Builder post(String path) {
        return request(path).header("Origin", ORIGIN).POST(HttpRequest.BodyPublishers.noBody());
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/auth" + path))
                .timeout(Duration.ofSeconds(10));
    }

    private static HttpResponse<String> send(HttpClient client, HttpRequest request) throws Exception {
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static String cookie(SessionGrant grant) {
        return "yms_session=" + grant.browserCookie();
    }

    private JsonNode data(HttpResponse<String> response) {
        return mapper.readTree(response.body()).path("data");
    }

    private void assertError(HttpResponse<String> response, ApiErrorCode expected) {
        assertThat(response.statusCode()).isEqualTo(expected.status().value());
        assertThat(mapper.readTree(response.body()).path("errorCode").stringValue()).isEqualTo(expected.name());
    }

    private static void assertNoStoredSession(HttpResponse<String> response) {
        assertThat(response.headers().firstValue("Set-Cookie")).isEmpty();
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
    }

    private static void await(CountDownLatch signal) {
        try {
            assertThat(signal.await(5, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AssertionError(failure);
        }
    }
}
