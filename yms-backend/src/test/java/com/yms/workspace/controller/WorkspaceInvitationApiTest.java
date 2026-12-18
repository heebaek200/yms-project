package com.yms.workspace.controller;

import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;

import com.yms.auth.service.SessionGrant;
import com.yms.auth.service.SessionIssuanceService;
import com.yms.auth.service.SessionService;
import com.yms.integration.mail.MailGateway;
import com.yms.support.MysqlTestConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(MysqlTestConfiguration.class)
class WorkspaceInvitationApiTest {
    private static final AtomicLong NEXT_ID = new AtomicLong(9801);
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JsonMapper json;
    @Autowired private SessionIssuanceService issuances;
    @Autowired private SessionService sessions;
    @MockitoBean private MailGateway mail;
    @LocalServerPort private int port;

    @Test
    void registeredInviteCommitsNotificationAndRestoresExistingMemberWithoutRestoringPrivilege() throws Exception {
        Account owner = account();
        Account former = account();
        Account outsider = account();
        long workspace = workspace(owner.id());
        long membership = member(workspace, former.id(), "ADMIN", "LEFT");
        try (HttpClient client = HttpClient.newHttpClient()) {
            String list = sentPath(workspace);
            assertCode(send(client, outsider, "POST", list, email(former.email())), 403, "FORBIDDEN_WORKSPACE_ACCESS");
            JsonNode posted = data(send(client, owner, "POST", list, email(former.email().toUpperCase(Locale.ROOT))), 201);
            long id = posted.path("invitationId").longValue();
            assertThat(posted.path("email").stringValue()).isEqualTo(former.email());
            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM notifications
                     WHERE workspace_invitation_id = ? AND user_id = ? AND actor_user_id = ?
                    """, Integer.class, id, former.id(), owner.id())).isOne();
            verifyNoInteractions(mail);
            assertThat(data(send(client, former, "GET", "/workspace-invitations", null), 200).size()).isOne();
            assertCode(send(client, outsider, "POST", action(id) + "/accept", null), 403,
                    "FORBIDDEN_WORKSPACE_INVITATION");
            assertCode(send(client, owner, "POST", list, email(former.email())), 409, "PENDING_INVITATION_EXISTS");
            JsonNode joined = data(send(client, former, "POST", action(id) + "/accept", null), 200);
            assertThat(joined.path("status").stringValue()).isEqualTo("ACCEPTED");
            assertThat(joined.path("workspace").path("myRole").stringValue()).isEqualTo("MEMBER");
            assertThat(jdbc.queryForObject("""
                    SELECT CONCAT(workspace_role, ':', status, ':', left_at IS NULL, ':', YEAR(joined_at))
                      FROM workspace_members WHERE workspace_member_id = ?
                    """, String.class, membership)).isEqualTo("MEMBER:ACTIVE:1:2020");
            assertCode(send(client, owner, "POST", list, email(former.email())), 409, "ALREADY_WORKSPACE_MEMBER");
            assertCode(send(client, owner, "DELETE", action(id), null), 409, "WORKSPACE_INVITATION_NOT_PENDING");
        }
    }

    @Test
    void failedMailLeavesCommittedInviteAndVerifiedLateSignupCanReject() throws Exception {
        Account owner = account();
        long workspace = workspace(owner.id());
        String email = "unregistered-" + workspace + "@example.test";
        doAnswer(context -> {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_invitations WHERE email = ?",
                    Integer.class, email)).isOne();
            String body = context.getArgument(2, String.class);
            Long target = jdbc.queryForObject("SELECT workspace_invitation_id FROM workspace_invitations WHERE email = ?",
                    Long.class, email);
            assertThat(body).contains("Test workspace", "http://localhost:5173/workspaces?invitationId=" + target + "\n",
                    "이메일");
            String html = context.getArgument(3, String.class);
            assertThat(html).contains("Test workspace", "href=\"http://localhost:5173/workspaces?invitationId=" + target + "\"",
                    "제작팀 초대 확인하기", "한국 시간");
            throw new IllegalStateException("SMTP unavailable for this test");
        }).when(mail).deliver(eq(email), eq("YMS 제작팀 초대"), anyString(), anyString());
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> response = send(client, owner, "POST", sentPath(workspace), email(email));
            long id = data(response, 201).path("invitationId").longValue();
            assertThat(json.readTree(response.body()).path("message").stringValue()).contains("메일 발송을 확인할 수 없습니다");
            verify(mail).deliver(eq(email), eq("YMS 제작팀 초대"), anyString(), anyString());
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notifications WHERE workspace_invitation_id = ?",
                    Integer.class, id)).isZero();
            Account receiver = account(NEXT_ID.getAndIncrement(), email);
            JsonNode list = data(send(client, receiver, "GET", "/workspace-invitations", null), 200);
            assertThat(list.path(0).path("invitationId").longValue()).isEqualTo(id);
            JsonNode result = data(send(client, receiver, "POST", action(id) + "/reject", null), 200);
            assertThat(result.path("status").stringValue()).isEqualTo("REJECTED");
            assertThat(result.has("workspace")).isFalse();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_members WHERE workspace_id = ? AND user_id = ?",
                    Integer.class, workspace, receiver.id())).isZero();
        }
    }

    @Test
    void expiresAtBoundaryRemainsPendingInHistoryAndCompetingResponsesOnlyCommitOnce() throws Exception {
        Account owner = account();
        Account receiver = account();
        long workspace = workspace(owner.id());
        try (HttpClient client = HttpClient.newHttpClient()) {
            String sent = sentPath(workspace);
            assertCode(send(client, owner, "GET", sent + "?page=second", null), 400, "INVALID_FILTER_OPTION");
            assertCode(send(client, owner, "GET", sent + "?size=101", null), 400, "INVALID_FILTER_OPTION");
            long expired = data(send(client, owner, "POST", sent, email(receiver.email())), 201)
                    .path("invitationId").longValue();
            jdbc.update("UPDATE workspace_invitations SET expires_at = UTC_TIMESTAMP() WHERE workspace_invitation_id = ?", expired);
            assertThat(data(send(client, receiver, "GET", "/workspace-invitations", null), 200).size()).isZero();
            assertThat(data(send(client, receiver, "GET", "/workspace-invitations?status=ALL", null), 200)
                    .path(0).path("status").stringValue()).isEqualTo("PENDING");
            JsonNode expiredPage = data(send(client, owner, "GET", sent + "?status=EXPIRED&page=99", null), 200);
            assertThat(expiredPage.path("page").intValue()).isOne();
            assertThat(expiredPage.path("items").path(0).path("invitationId").longValue()).isEqualTo(expired);
            assertCode(send(client, receiver, "POST", action(expired) + "/accept", null), 409, "WORKSPACE_INVITATION_EXPIRED");

            long id = data(send(client, owner, "POST", sent, email(receiver.email())), 201).path("invitationId").longValue();
            CompletableFuture<HttpResponse<String>> accepting = client.sendAsync(request(receiver, "POST", action(id) + "/accept", null),
                    HttpResponse.BodyHandlers.ofString());
            CompletableFuture<HttpResponse<String>> cancelling = client.sendAsync(request(owner, "DELETE", action(id), null),
                    HttpResponse.BodyHandlers.ofString());
            HttpResponse<String> ack = accepting.get();
            HttpResponse<String> done = cancelling.get();
            assertThat(List.of(ack.statusCode(), done.statusCode())).containsExactlyInAnyOrder(200, 409);
            assertCode(ack.statusCode() == 409 ? ack : done, 409, "WORKSPACE_INVITATION_NOT_PENDING");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_members WHERE workspace_id = ? AND user_id = ?",
                    Integer.class, workspace, receiver.id())).isEqualTo(ack.statusCode() == 200 ? 1 : 0);
        }
    }

    @Test
    void recipientLimitSpansWorkspacesAndRefusedRequestLeavesNoSmtpReservation() throws Exception {
        Account owner = account();
        String email = "rate-" + owner.id() + "@example.test";
        try (HttpClient client = HttpClient.newHttpClient()) {
            for (int index = 0; index < 3; index++) {
                long id = data(send(client, owner, "POST", sentPath(workspace(owner.id())), email(email)), 201)
                        .path("invitationId").longValue();
                assertThat(send(client, owner, "DELETE", action(id), null).statusCode()).isEqualTo(200);
            }
            Integer before = smtpReservations();
            HttpResponse<String> limited = send(client, owner, "POST", sentPath(workspace(owner.id())), email(email));
            assertCode(limited, 429, "WORKSPACE_INVITATION_RATE_LIMITED");
            assertThat(limited.headers().firstValue("Retry-After").map(Long::parseLong)).hasValueSatisfying(
                    seconds -> assertThat(seconds).isBetween(1L, 86_400L));
            assertThat(smtpReservations()).isEqualTo(before);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workspace_invitations WHERE email = ?",
                    Integer.class, email)).isEqualTo(3);
        }
    }

    private Account account() throws Exception {
        long id = NEXT_ID.getAndIncrement();
        return account(id, "invitation-" + id + "@example.test");
    }

    private Account account(long id, String email) throws Exception {
        jdbc.update("INSERT INTO users (user_id, email, name, created_at) VALUES (?, ?, 'Test user', UTC_TIMESTAMP())", id, email);
        jdbc.update("INSERT INTO user_policy_consents (user_id, policy_version, accepted_at) VALUES (?, 'test-v1', UTC_TIMESTAMP(3))", id);
        String issuance = issuances.prepare(InetAddress.getByName("192.0.2.98"));
        return new Account(id, email, sessions.issue(issuance, sessions.captureReplacement(null), id, "EMAIL_PASSWORD"));
    }

    private long workspace(long owner) {
        long id = NEXT_ID.getAndIncrement();
        jdbc.update("INSERT INTO workspaces (workspace_id, name, is_deleted, created_at) VALUES (?, 'Test workspace', FALSE, UTC_TIMESTAMP())", id);
        member(id, owner, "OWNER", "ACTIVE");
        return id;
    }

    private long member(long workspaceId, long userId, String role, String status) {
        long id = NEXT_ID.getAndIncrement();
        jdbc.update("""
                INSERT INTO workspace_members (workspace_member_id, workspace_id, user_id, workspace_role, status, joined_at, left_at, created_at)
                VALUES (?, ?, ?, ?, ?, '2020-01-01 00:00:00', ?, UTC_TIMESTAMP())
                """, id, workspaceId, userId, role, status, "ACTIVE".equals(status) ? null : "2021-01-01 00:00:00");
        return id;
    }

    private Integer smtpReservations() {
        return jdbc.queryForObject("SELECT JSON_LENGTH(event_times) FROM auth_request_limits WHERE scope = 'SMTP_MAIL_DAILY'",
                Integer.class);
    }

    private HttpResponse<String> send(HttpClient client, Account account, String method, String path, String body)
            throws Exception {
        return client.send(request(account, method, path, body), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest request(Account account, String method, String path, String body) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api" + path))
                .timeout(Duration.ofSeconds(8)).header("Authorization", "Bearer " + account.session().accessToken());
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        return request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private JsonNode data(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        return json.readTree(response.body()).path("data");
    }

    private void assertCode(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(json.readTree(response.body()).path("errorCode").stringValue()).isEqualTo(code);
    }

    private static String sentPath(long workspaceId) {
        return "/workspaces/" + workspaceId + "/invitations";
    }

    private static String action(long id) {
        return "/workspace-invitations/" + id;
    }

    private static String email(String email) {
        return "{\"email\":\"" + email + "\"}";
    }

    private record Account(long id, String email, SessionGrant session) {
    }
}
