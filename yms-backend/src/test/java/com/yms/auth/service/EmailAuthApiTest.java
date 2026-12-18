package com.yms.auth.service;

import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import com.yms.integration.mail.MailGateway;
import com.yms.support.MysqlTestConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.task.TaskExecutor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({MysqlTestConfiguration.class, EmailAuthApiTest.MailConfiguration.class})
class EmailAuthApiTest {
    private static final String ORIGIN = "http://localhost:5173";
    private static final InetAddress ISSUANCE_SOURCE = InetAddress.getLoopbackAddress();

    @LocalServerPort
    private int port;

    @Autowired
    private JsonMapper json;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private CapturingMail mail;

    @Autowired
    private PasswordEncoder passwords;

    @Autowired
    private SessionIssuanceService issuances;

    @Autowired
    private SignupTokenService signupTokens;

    @Autowired
    private PlatformTransactionManager transactions;

    @MockitoSpyBean
    private AuthRateLimitService limits;

    @MockitoSpyBean(name = "verificationMailExecutor")
    private TaskExecutor mailTasks;

    @Test
    void onlyMatchingPendingInvitationsTravelWithTheSignupLink() throws Exception {
        String owner = "invite-owner@example.test";
        addAccount(owner, "unused");
        jdbc.update("INSERT INTO workspaces (name, is_deleted, created_at) VALUES ('Signup links', FALSE, UTC_TIMESTAMP())");
        long workspace = jdbc.queryForObject("SELECT workspace_id FROM workspaces WHERE name = 'Signup links'", Long.class);
        jdbc.update("""
                INSERT INTO workspace_members (workspace_id, user_id, workspace_role, status, joined_at, created_at)
                SELECT ?, user_id, 'OWNER', 'ACTIVE', UTC_TIMESTAMP(), UTC_TIMESTAMP() FROM users WHERE email = ?
                """, workspace, owner);
        long member = jdbc.queryForObject("SELECT workspace_member_id FROM workspace_members WHERE workspace_id = ?",
                Long.class, workspace);
        try (HttpClient client = HttpClient.newHttpClient()) {
            String accepted = null;
            for (String scenario : List.of("valid", "other", "expired", "cancelled", "unlimited")) {
                String email = scenario + "-invite@example.test";
                jdbc.update("""
                        INSERT INTO workspace_invitations (workspace_id, email, invited_by_member_id, status, sent_at, expires_at)
                        VALUES (?, ?, ?, ?, UTC_TIMESTAMP(), TIMESTAMPADD(DAY, ?, UTC_TIMESTAMP()))
                        """, workspace, email, member, scenario.equals("cancelled") ? "CANCELLED" : "PENDING",
                        scenario.equals("unlimited") ? null : (scenario.equals("expired") ? -1 : 1));
                long id = jdbc.queryForObject("SELECT workspace_invitation_id FROM workspace_invitations WHERE email = ?",
                        Long.class, email);
                String recipient = scenario.equals("other") ? "different@example.test" : email;
                HttpResponse<String> response = post(client, "/signup",
                        Map.of("email", " " + recipient.toUpperCase(Locale.ROOT) + " ", "invitationId", id), null);
                assertThat(response.statusCode()).isEqualTo(202);
                if (accepted == null) {
                    accepted = response.body();
                }
                assertThat(response.body()).isEqualTo(accepted);
                CapturingMail.Delivery sent = mail.deliveries.poll(5, TimeUnit.SECONDS);
                assertThat(sent).isNotNull();
                assertThat(sent.recipient()).isEqualTo(recipient);
                String query = scenario.equals("valid") || scenario.equals("unlimited") ? "?invitationId=" + id : "";
                String prefix = ORIGIN + "/signup/confirm" + query + "#token=";
                assertThat(sent.body()).contains(prefix);
                assertThat(sent.html()).contains("href=\"" + prefix);
            }
        }
    }

    @Test
    void invalidInvitationNumbersAreRejectedBeforeMailReservation() throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            for (Object id : List.of(0, -1, 1.5, "42")) {
                assertError(post(client, "/signup", Map.of("email", "invalid-id@example.test", "invitationId", id),
                        null), 400, "INVALID_INPUT_VALUE");
            }
        }
    }

    @Test
    void acceptsAnAddressPrivatelyThenCreatesAnAccountAndConsumesEverySignupLink() throws Exception {
        String known = "registered@example.test";
        String fresh = "verified@example.test";
        addAccount(known, passwords.encode("already-registered"));
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> alreadyRegistered = post(client, "/signup", Map.of("email", known), null);
            HttpResponse<String> requested = post(client, "/signup", Map.of("email", " Verified@Example.Test "), null);
            assertThat(requested.statusCode()).isEqualTo(202);
            assertThat(alreadyRegistered.statusCode()).isEqualTo(202);
            assertThat(alreadyRegistered.body()).isEqualTo(requested.body());
            assertThat(requested.headers().firstValue("Set-Cookie")).isEmpty();
            assertThat(read(requested).path("data").isNull()).isTrue();
            assertThat(accountCount(fresh)).isZero();

            CapturingMail.Delivery sent = mail.deliveries.poll(5, TimeUnit.SECONDS);
            assertThat(sent).isNotNull();
            assertThat(sent.recipient()).isEqualTo(fresh);
            assertThat(sent.body()).contains(ORIGIN + "/signup/confirm#token=");
            String link = sent.body().substring(sent.body().lastIndexOf("#token=") + 7).strip();
            assertThat(sent.html()).contains("href=\"" + ORIGIN + "/signup/confirm#token=" + link + "\"");
            String anotherLink = signupTokens.issueEmail(fresh);
            String issuance = prepare();
            String password = " 1234 ";
            HttpResponse<String> completed = post(client, "/signup/confirm",
                    Map.of("token", link, "name", "  Verified creator  ", "password", password), issuance);
            assertThat(completed.statusCode()).isEqualTo(201);
            assertThat(completed.headers().firstValue("Set-Cookie").orElseThrow())
                    .contains("yms_session=", "Path=/api/auth", "Max-Age=28800", "Secure", "HttpOnly", "SameSite=Lax")
                    .doesNotContain("Domain=");
            JsonNode profile = read(completed).path("data");
            assertThat(profile.path("email").asText()).isEqualTo(fresh);
            assertThat(profile.path("name").asText()).isEqualTo("Verified creator");
            assertThat(profile.path("roles").size()).isZero();
            assertThat(profile.path("profileSetupRequired").asBoolean()).isTrue();
            assertThat(profile.path("policyConsentRequired").asBoolean()).isTrue();
            assertThat(completed.body()).doesNotContain(link, password);
            assertThat(passwords.matches(password, jdbc.queryForObject(
                    "SELECT password_hash FROM users WHERE email = ?", String.class, fresh))).isTrue();

            HttpResponse<String> consumed = post(client, "/signup/confirm",
                    Map.of("token", anotherLink, "name", "Another creator", "password", "new-password"), prepare());
            assertError(consumed, 400, "INVALID_SIGNUP_TOKEN");
            assertThat(mail.deliveries.poll(200, TimeUnit.MILLISECONDS)).isNull();
        }
    }

    @Test
    void rejectsAClosedIssuanceWithoutCreatingAnAccountOrConsumingTheLink() throws Exception {
        String email = "retained@example.test";
        String link = signupTokens.issueEmail(email);
        String closed = prepare();
        issuances.resolve(closed, null);
        Map<String, String> details = Map.of("token", link, "name", "Retry person", "password", "retry-password");
        try (HttpClient client = HttpClient.newHttpClient()) {
            assertError(post(client, "/signup/confirm", details, closed), 409, "AUTH_SESSION_CHANGED");
            assertThat(accountCount(email)).isZero();
            HttpResponse<String> retried = post(client, "/signup/confirm", details, prepare());
            assertThat(retried.statusCode()).isEqualTo(201);
            assertThat(accountCount(email)).isOne();
        }
    }

    @Test
    void rejectsAnUnavailableIssuanceBeforeCheckingCredentialsOrConsumingAnAttempt() throws Exception {
        String expired = prepare();
        jdbc.update("""
                UPDATE auth_session_issuances
                   SET created_at = UTC_TIMESTAMP() - INTERVAL 3 MINUTE
                     , expires_at = UTC_TIMESTAMP() - INTERVAL 1 MINUTE
                 WHERE token_hash = ?
                """, OpaqueTokens.hash(OpaqueTokens.decodeOrNull(expired, 32)));
        String missing = OpaqueTokens.encode(OpaqueTokens.randomBytes(32));
        try (HttpClient client = HttpClient.newHttpClient()) {
            assertError(post(client, "/login", Map.of("email", "not-present@example.test", "password", "wrong"), expired),
                    409, "AUTH_SESSION_CHANGED");
            assertError(post(client, "/signup/confirm",
                    Map.of("token", OpaqueTokens.encode(OpaqueTokens.randomBytes(32)), "name", "Person",
                            "password", "password"), missing), 409, "AUTH_SESSION_CHANGED");
        }
    }

    @Test
    void differentLinksForOneAddressCannotBothCreateAnAccount() throws Exception {
        String email = "concurrent@example.test";
        String first = signupTokens.issueEmail(email);
        String second = signupTokens.issueEmail(email);
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpRequest left = request("/signup/confirm",
                    Map.of("token", first, "name", "First person", "password", "first-password"), prepare());
            HttpRequest right = request("/signup/confirm",
                    Map.of("token", second, "name", "Second person", "password", "second-password"), prepare());
            CompletableFuture<HttpResponse<String>> firstResponse = client.sendAsync(left,
                    HttpResponse.BodyHandlers.ofString());
            CompletableFuture<HttpResponse<String>> secondResponse = client.sendAsync(right,
                    HttpResponse.BodyHandlers.ofString());
            List<HttpResponse<String>> responses = List.of(firstResponse.get(10, TimeUnit.SECONDS),
                    secondResponse.get(10, TimeUnit.SECONDS));
            assertThat(responses).extracting(HttpResponse::statusCode).containsExactlyInAnyOrder(201, 400);
            HttpResponse<String> rejected = responses.stream().filter(response -> response.statusCode() == 400)
                    .findFirst().orElseThrow();
            assertError(rejected, 400, "INVALID_SIGNUP_TOKEN");
            assertThat(accountCount(email)).isOne();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM signup_tokens WHERE email = ?", Long.class, email)).isZero();
        }
    }

    @Test
    void acceptedMailCreatesNoLinkWhenTheAddressIsRegisteredDuringDispatch() throws Exception {
        String email = "mail-registration-race@example.test";
        signupTokens.issueEmail(email);
        BlockingQueue<Runnable> queued = new LinkedBlockingQueue<>();
        doAnswer(invocation -> {
            queued.add(invocation.getArgument(0));
            return null;
        }).when(mailTasks).execute(any(Runnable.class));

        try (HttpClient client = HttpClient.newHttpClient()) {
            assertThat(post(client, "/signup", Map.of("email", email), null).statusCode()).isEqualTo(202);
        }
        Runnable dispatch = queued.poll(5, TimeUnit.SECONDS);
        assertThat(dispatch).isNotNull();

        CountDownLatch dispatcherLock = new CountDownLatch(1);
        Thread registrar = Thread.currentThread();
        AuthRateLimitService spy = AopTestUtils.getUltimateTargetObject(limits);
        doAnswer(invocation -> {
            if (Thread.currentThread() != registrar) {
                dispatcherLock.countDown();
            }
            return invocation.callRealMethod();
        }).when(spy).lockSignupAddress(email);

        try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
            TransactionTemplate registration = new TransactionTemplate(transactions);
            registration.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
            Future<?> delivery = registration.execute(status -> {
                limits.lockSignupAddress(email);
                addAccount(email, null);
                signupTokens.consumeAddress(email);
                Future<?> pending = worker.submit(dispatch);
                awaitMailLock(dispatcherLock);
                return pending;
            });
            assertThat(delivery).isNotNull();
            delivery.get(10, TimeUnit.SECONDS);
        }

        assertThat(accountCount(email)).isOne();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM signup_tokens WHERE email = ?", Long.class, email)).isZero();
        assertThat(mail.deliveries).noneMatch(delivery -> delivery.recipient().equals(email));
    }

    @Test
    void verifiesAnExistingPasswordWithoutTrimmingAndDoesNotReuseAnIssuance() throws Exception {
        String email = "legacy@example.test";
        String password = " abc ";
        addAccount(email, passwords.encode(password));
        String issuance = prepare();
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> invalid = post(client, "/login", Map.of("email", email, "password", password.strip()), issuance);
            assertError(invalid, 401, "INVALID_CREDENTIALS");
            HttpResponse<String> signed = post(client, "/login", Map.of("email", " LEGACY@EXAMPLE.TEST ",
                    "password", password), issuance);
            assertThat(signed.statusCode()).isEqualTo(200);
            assertThat(signed.headers().firstValue("Cache-Control")).hasValue("no-store");
            assertThat(read(signed).path("data").path("tokenType").asText()).isEqualTo("Bearer");
            assertError(post(client, "/login", Map.of("email", email, "password", password), issuance),
                    409, "AUTH_SESSION_CHANGED");
        }
    }

    @Test
    void treatsMissingAndPasswordlessAccountsLikeWrongPasswordsAndLimitsFailures() throws Exception {
        String passwordless = "google-user@example.test";
        addAccount(passwordless, null);
        String attempted = "wrong-password";
        String email = "unregistered@example.test";
        String issuance = prepare();
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> known = post(client, "/login", Map.of("email", passwordless, "password", attempted), issuance);
            assertError(known, 401, "INVALID_CREDENTIALS");
            for (int failure = 0; failure < 5; failure++) {
                HttpResponse<String> missing = post(client, "/login", Map.of("email", email, "password", attempted), issuance);
                assertError(missing, 401, "INVALID_CREDENTIALS");
                assertThat(missing.body()).isEqualTo(known.body());
            }
            HttpResponse<String> limited = post(client, "/login", Map.of("email", email, "password", attempted), issuance);
            assertError(limited, 429, "AUTH_RATE_LIMITED");
            assertThat(limited.headers().firstValue("Retry-After").map(Integer::parseInt).orElse(0)).isPositive();
        }
    }

    @Test
    void rejectsMalformedInputAndDoesNotEchoPasswordOrSignupToken() throws Exception {
        String password = "한".repeat(25);
        String token = "not-a-valid-token";
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> login = post(client, "/login",
                    Map.of("email", "valid@example.test", "password", password), prepare());
            assertError(login, 400, "INVALID_INPUT_VALUE");
            assertThat(login.body()).doesNotContain(password);
            assertError(post(client, "/login", Map.of("email", "valid@example.test", "password", 123456), prepare()),
                    400, "INVALID_INPUT_VALUE");
            String validLink = signupTokens.issueEmail("name-type@example.test");
            assertError(post(client, "/signup/confirm", Map.of("name", 1234, "password", "temporary", "token", validLink),
                    prepare()), 400, "INVALID_INPUT_VALUE");
            assertThat(accountCount("name-type@example.test")).isZero();
            HttpResponse<String> signup = post(client, "/signup/confirm",
                    Map.of("name", "Valid person", "password", "temporary", "token", token), prepare());
            assertError(signup, 400, "INVALID_INPUT_VALUE");
            assertThat(signup.body()).doesNotContain(token, "temporary");
        }
    }

    @Test
    void countsSupplementaryNameCharactersConsistentlyWithTheProfile() throws Exception {
        String email = "unicode-name@example.test";
        String link = signupTokens.issueEmail(email);
        String supplementary = "\uD83D\uDE00";
        try (HttpClient client = HttpClient.newHttpClient()) {
            assertError(post(client, "/signup/confirm",
                    Map.of("name", supplementary, "password", "temporary", "token", link), prepare()),
                    400, "INVALID_INPUT_VALUE");
            assertThat(accountCount(email)).isZero();
            String name = supplementary.repeat(50);
            HttpResponse<String> accepted = post(client, "/signup/confirm",
                    Map.of("name", name, "password", "temporary", "token", link), prepare());
            assertThat(accepted.statusCode()).as(accepted.body()).isEqualTo(201);
            assertThat(read(accepted).path("data").path("name").stringValue()).isEqualTo(name);
        }
    }

    private String prepare() {
        return issuances.prepare(ISSUANCE_SOURCE);
    }

    private void addAccount(String email, String hash) {
        jdbc.update("""
                INSERT INTO users (email, password_hash, name, created_at)
                VALUES (?, ?, 'Existing account', UTC_TIMESTAMP())
                """, email, hash);
    }

    private long accountCount(String email) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE email = ?", Long.class, email);
    }

    private static void awaitMailLock(CountDownLatch dispatcherLock) {
        try {
            assertThat(dispatcherLock.await(10, TimeUnit.SECONDS)).as("mail reaches the signup address lock").isTrue();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted while waiting for mail dispatch", interrupted);
        }
    }

    private HttpResponse<String> post(HttpClient client, String path, Object body, String issuance) throws Exception {
        return client.send(request(path, body, issuance), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest request(String path, Object body, String issuance) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/auth" + path))
                .header("Origin", ORIGIN).header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(10)).POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        if (issuance != null) {
            builder.header("X-YMS-Session-Issuance", issuance);
        }
        return builder.build();
    }

    private JsonNode read(HttpResponse<String> response) {
        return json.readTree(response.body());
    }

    private void assertError(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as("response: %s", response.body()).isEqualTo(status);
        assertThat(read(response).path("errorCode").asText()).isEqualTo(code);
        assertThat(response.headers().firstValue("Set-Cookie")).isEmpty();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class MailConfiguration {
        @Bean
        @Primary
        CapturingMail emailAuthMail() {
            return new CapturingMail();
        }
    }

    private static final class CapturingMail implements MailGateway {
        private final BlockingQueue<Delivery> deliveries = new LinkedBlockingQueue<>();

        @Override
        public void deliver(String recipient, String subject, String body, String html) {
            deliveries.add(new Delivery(recipient, body, html));
        }

        private record Delivery(String recipient, String body, String html) {
        }
    }
}
