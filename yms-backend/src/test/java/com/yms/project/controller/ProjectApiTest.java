package com.yms.project.controller;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import com.yms.auth.service.SessionGrant;
import com.yms.auth.service.SessionIssuanceService;
import com.yms.auth.service.SessionService;
import com.yms.support.MysqlTestConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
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
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "yms.test.api=projects")
@Import(MysqlTestConfiguration.class)
class ProjectApiTest {
    private static final AtomicLong IDS = new AtomicLong(12401);
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JsonMapper json;
    @Autowired private SessionService sessions;
    @Autowired private SessionIssuanceService issuances;
    @LocalServerPort private int port;

    @Test
    void initialParticipantAndStatusHistoryRespectMemberAndManagerVisibility() throws Exception {
        Account manager = account();
        Account owner = account();
        Account outsider = account();
        Workspace team = workspace(manager);
        member(team.id(), owner.id(), "MEMBER");
        try (HttpClient client = HttpClient.newHttpClient()) {
            JsonNode created = data(send(client, owner, "POST", projects(team), """
                    {"title":"  Lighting tests  ","channelId":%d,"projectGroupId":%d,
                    "defaultVideoType":"LONG","status":"EDITING","dueDate":"2026-08-01","plannedUploadDate":"2026-08-02"}
                    """.formatted(team.channel(), team.group())), 201);
            JsonNode info = created.path("projectInfo");
            long id = info.path("projectId").longValue();
            assertThat(info.path("title").stringValue()).isEqualTo("Lighting tests");
            assertThat(info.path("version").longValue()).isZero();
            assertThat(info.path("projectGroupId").isNull()).isTrue();
            assertThat(info.has("workerAmount")).isFalse();
            assertThat(created.path("myPermission").stringValue()).isEqualTo("EDIT");
            assertThat(created.path("projectMembers").path(0).path("isOwner").booleanValue()).isTrue();
            assertThat(created.path("statusHistory").path(0).path("previousStatus").isNull()).isTrue();
            assertThat(created.path("statusHistory").path(0).path("status").stringValue()).isEqualTo("EDITING");
            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM chat_room_reads rr JOIN project_members pm ON pm.project_member_id = rr.project_member_id
                     WHERE pm.project_id = ?
                    """, Integer.class, id))
                    .isOne();

            JsonNode adminView = data(send(client, manager, "GET", path(id), null), 200);
            assertThat(adminView.path("myPermission").isNull()).isTrue();
            assertThat(adminView.path("projectInfo").path("workerAmount").stringValue()).isEqualTo("0.00");
            assertError(send(client, outsider, "GET", path(id), null), 404, "PROJECT_NOT_FOUND");
            assertError(send(client, outsider, "GET", projects(team), null), 403, "FORBIDDEN_WORKSPACE_ACCESS");

            JsonNode page = data(send(client, owner, "GET", projects(team) + "?group=UNGROUPED&page=99&keyword=LIGHTING", null), 200);
            assertThat(page.path("page").intValue()).isOne();
            assertThat(page.path("items").path(0).path("myAccessRole").stringValue()).isEqualTo("PROJECT_OWNER");
            assertThat(page.path("items").path(0).path("isParticipant").booleanValue()).isTrue();
            assertThat(data(send(client, manager, "GET", projects(team) + "/filter-options", null), 200)
                    .path("projectGroups").size()).isOne();
            assertThat(data(send(client, owner, "GET", projects(team) + "/filter-options", null), 200)
                    .path("projectGroups").size()).isZero();
        }
    }

    @Test
    void versionNoOpsAndArchiveReopeningKeepStatusHistoryAndExpectedVersion() throws Exception {
        Account manager = account();
        Workspace team = workspace(manager);
        try (HttpClient client = HttpClient.newHttpClient()) {
            long id = create(client, manager, team, "Archive check", "Optional content");
            assertError(send(client, manager, "POST", path(id) + "/archive", "{\"expectedVersion\":0}"),
                    409, "PROJECT_STATUS_NOT_ARCHIVABLE");
            JsonNode uploaded = data(send(client, manager, "PATCH", path(id), "{\"expectedVersion\":0,\"status\":\"UPLOADED\"}"), 200);
            assertThat(uploaded.path("projectInfo").path("version").longValue()).isOne();
            assertThat(uploaded.path("projectInfo").path("content").stringValue()).isEqualTo("Optional content");
            assertThat(uploaded.path("statusHistory").size()).isEqualTo(2);
            assertError(send(client, manager, "PATCH", path(id), "{\"expectedVersion\":0,\"title\":\"Stale\"}"),
                    409, "PROJECT_VERSION_CONFLICT");
            JsonNode archived = data(send(client, manager, "POST", path(id) + "/archive", "{\"expectedVersion\":1}"), 200);
            JsonNode duplicate = data(send(client, manager, "POST", path(id) + "/archive", "{\"expectedVersion\":2}"), 200);
            assertThat(archived.path("projectInfo").path("archivedAt").stringValue()).isEqualTo(
                    duplicate.path("projectInfo").path("archivedAt").stringValue());
            assertThat(duplicate.path("projectInfo").path("version").longValue()).isEqualTo(2);
            JsonNode reopened = data(send(client, manager, "PATCH", path(id),
                    "{\"expectedVersion\":2,\"status\":\"EDITING\",\"content\":null}"), 200);
            assertThat(reopened.path("projectInfo").path("version").longValue()).isEqualTo(3);
            assertThat(reopened.path("projectInfo").path("archivedAt").isNull()).isTrue();
            assertThat(reopened.path("projectInfo").path("archived").booleanValue()).isFalse();
            assertThat(reopened.path("projectInfo").path("content").isNull()).isTrue();
            assertThat(reopened.path("statusHistory").path(2).path("previousStatus").stringValue()).isEqualTo("UPLOADED");
        }
    }

    @Test
    void projectDeletionRequiresExplicitPrimaryReassignmentAndPreservesContentLinkHistory() throws Exception {
        Account manager = account();
        Workspace team = workspace(manager);
        try (HttpClient client = HttpClient.newHttpClient()) {
            long first = create(client, manager, team, "First", "Data one");
            long second = create(client, manager, team, "Second", "Data two");
            long contentId = IDS.getAndIncrement();
            jdbc.update("""
                    INSERT INTO video_contents (video_content_id, workspace_id, primary_project_id, title, video_type, created_at)
                    VALUES (?, ?, ?, 'Shared content', 'LONG', UTC_TIMESTAMP())
                    """, contentId, team.id(), first);
            jdbc.update("""
                    INSERT INTO project_video_contents (project_id, video_content_id, linked_at)
                    VALUES (?, ?, UTC_TIMESTAMP()), (?, ?, UTC_TIMESTAMP())
                    """, first, contentId, second, contentId);
            assertThat(data(send(client, manager, "GET", path(first), null), 200).path("videoContents")
                    .path(0).path("connectedProjectCount").intValue()).isEqualTo(2);
            assertError(send(client, manager, "DELETE", path(first), "{\"expectedVersion\":0}"),
                    409, "PRIMARY_PROJECT_REASSIGNMENT_REQUIRED");
            assertThat(jdbc.queryForObject("SELECT primary_project_id FROM video_contents WHERE video_content_id = ?",
                    Long.class, contentId)).isEqualTo(first);
            JsonNode deleted = data(send(client, manager, "DELETE", path(first), """
                    {"expectedVersion":0,"primaryProjectReassignments":[{"videoContentId":%d,"newPrimaryProjectId":%d}]}
                    """.formatted(contentId, second)), 200);
            assertThat(deleted.path("projectId").longValue()).isEqualTo(first);
            assertError(send(client, manager, "GET", path(first), null), 404, "PROJECT_NOT_FOUND");
            JsonNode contentView = data(send(client, manager, "GET", path(second), null), 200).path("videoContents").path(0);
            assertThat(contentView.path("primaryProjectId").longValue()).isEqualTo(second);
            assertThat(contentView.path("version").longValue()).isOne();
            assertThat(contentView.path("connectedProjectCount").intValue()).isEqualTo(2);
            assertThat(contentView.path("connectedProjectIds").size()).isOne();
            assertThat(contentView.path("primaryProjectHistory").path(0).path("fromProjectId").longValue()).isEqualTo(first);
            assertThat(contentView.path("primaryProjectHistory").path(0).path("toProjectId").longValue()).isEqualTo(second);
        }
    }

    /** 격리된 두 테스트 계정으로 실제 프론트엔드 모듈과 서버의 계약을 함께 검사한다. */
    @Test
    @EnabledIfEnvironmentVariable(named = "YMS_FRONTEND_REST_TEST", matches = "true")
    void frontendCollaborationAndFinance() throws Exception {
        Account owner = account();
        Account worker = account();
        Process process = new ProcessBuilder("node", "tests/rest.integration.mjs", String.valueOf(port))
                .directory(Path.of("../yms-frontend").toFile())
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.INHERIT)
                .start();
        try {
            // 테스트 세션은 명령행이나 로그에 남기지 않는다.
            try (var input = process.outputWriter(StandardCharsets.UTF_8)) {
                for (Account actor : new Account[]{owner, worker}) {
                    input.write(actor.id() + " " + actor.session().accessToken() + "\n");
                }
            }
            assertThat(process.waitFor(90, TimeUnit.SECONDS)).isTrue();
            assertThat(process.exitValue()).isZero();
        } finally {
            process.destroyForcibly();
        }
    }

    private long create(HttpClient client, Account actor, Workspace team, String title, String content) throws Exception {
        return data(send(client, actor, "POST", projects(team), """
                {"title":"%s","content":"%s","channelId":%d,"defaultVideoType":"LONG"}
                """.formatted(title, content, team.channel())), 201).path("projectInfo").path("projectId").longValue();
    }

    private Account account() throws Exception {
        long id = IDS.getAndIncrement();
        jdbc.update("INSERT INTO users (user_id, email, name, created_at) VALUES (?, ?, 'Producer', UTC_TIMESTAMP())",
                id, "project-" + id + "@example.test");
        jdbc.update("INSERT INTO user_policy_consents (user_id, policy_version, accepted_at) VALUES (?, 'test-v1', UTC_TIMESTAMP(3))", id);
        String issuance = issuances.prepare(InetAddress.getByName("192.0.2.124"));
        return new Account(id, sessions.issue(issuance, sessions.captureReplacement(null), id, "EMAIL_PASSWORD"));
    }

    private Workspace workspace(Account owner) {
        long id = IDS.getAndIncrement();
        long channel = IDS.getAndIncrement();
        long group = IDS.getAndIncrement();
        jdbc.update("INSERT INTO workspaces (workspace_id, name, is_deleted, created_at) VALUES (?, 'Production', FALSE, UTC_TIMESTAMP())", id);
        long member = member(id, owner.id(), "OWNER");
        jdbc.update("""
                INSERT INTO channels (channel_id, workspace_id, name, integration_status, is_active, created_at)
                VALUES (?, ?, 'Manual channel', 'MANUAL', TRUE, UTC_TIMESTAMP())
                """, channel, id);
        jdbc.update("""
                INSERT INTO project_groups (project_group_id, workspace_id, name, status, created_by_member_id, created_at)
                VALUES (?, ?, 'Planning group', 'PLANNING', ?, UTC_TIMESTAMP())
                """, group, id, member);
        return new Workspace(id, channel, group);
    }

    private long member(long workspace, long user, String role) {
        long id = IDS.getAndIncrement();
        jdbc.update("""
                INSERT INTO workspace_members (workspace_member_id, workspace_id, user_id, workspace_role, status, joined_at, created_at)
                VALUES (?, ?, ?, ?, 'ACTIVE', UTC_TIMESTAMP(), UTC_TIMESTAMP())
                """, id, workspace, user, role);
        return id;
    }

    private HttpResponse<String> send(HttpClient client, Account actor, String method, String target, String body)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api" + target))
                .timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer " + actor.session().accessToken());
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

    private void assertError(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(json.readTree(response.body()).path("errorCode").stringValue()).isEqualTo(code);
    }

    private static String projects(Workspace workspace) {
        return "/workspaces/" + workspace.id() + "/projects";
    }

    private static String path(long projectId) {
        return "/projects/" + projectId;
    }

    private record Workspace(long id, long channel, long group) {
    }

    private record Account(long id, SessionGrant session) {
    }
}
