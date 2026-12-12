package com.yms.youtube.controller;

import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.auth.service.SessionGrant;
import com.yms.auth.service.SessionIssuanceService;
import com.yms.auth.service.SessionService;
import com.yms.integration.youtube.YouTubeClient;
import com.yms.integration.youtube.YouTubeClient.Metrics;
import com.yms.youtube.service.YoutubePerformanceRetention;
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
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(MysqlTestConfiguration.class)
class VideoYoutubeApiTest {
    private static final AtomicLong IDS = new AtomicLong(15301);
    private static final String WATCH_ID = "dQw4w9WgXcQ";
    private static final String OTHER_ID = "alpha_00001";
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JsonMapper json;
    @Autowired private SessionService sessions;
    @Autowired private SessionIssuanceService issuances;
    @Autowired private YoutubePerformanceRetention retention;
    @MockitoBean private YouTubeClient youtube;
    @LocalServerPort private int port;

    @Test
    void linksAndPrimaryAreVersionedAndOnlyUnpublishedSingleLinkedContentCanBeDeleted() throws Exception {
        Account owner = account();
        Account viewer = account();
        Team team = team(owner);
        long viewerId = membership(team.id(), viewer.id(), "MEMBER");
        try (HttpClient client = HttpClient.newHttpClient()) {
            long first = project(client, owner, team, "Source");
            long second = project(client, owner, team, "B roll");
            jdbc.update("""
                    INSERT INTO project_members (project_id, workspace_member_id, permission_level, is_active, joined_at)
                    VALUES (?, ?, 'VIEW', TRUE, UTC_TIMESTAMP())
                    """, first, viewerId);
            JsonNode created = data(send(client, owner, "POST", projectPath(first) + "/video-contents",
                    "{\"title\":\"  First cut  \",\"videoType\":\"LONG\"}"), 201);
            long id = created.path("videoContentId").longValue();
            String target = contentPath(id);
            assertThat(created.path("version").longValue()).isZero();
            assertThat(created.path("title").stringValue()).isEqualTo("First cut");
            assertThat(created.path("primaryProjectHistory").path(0).path("fromProjectId").isNull()).isTrue();
            assertThat(created.path("publications").size()).isZero();
            error(send(client, viewer, "PATCH", target, "{\"title\":\"Denied\",\"expectedVersion\":0}"),
                    403, "VIDEO_CONTENT_FORBIDDEN");
            JsonNode page = data(send(client, owner, "GET", target + "/project-candidates?sourceProjectId=" + first
                    + "&keyword=B%20ROLL&page=999", null), 200);
            assertThat(page.path("page").longValue()).isOne();
            assertThat(page.path("items").path(0).path("projectId").longValue()).isEqualTo(second);
            assertThat(page.path("connectedProjects").path(0).path("primary").booleanValue()).isTrue();
            String extra = target + "/projects/" + second;
            assertThat(data(send(client, owner, "POST", extra, version(0)), 200).path("version").longValue()).isOne();
            assertThat(data(send(client, owner, "POST", extra, version(1)), 200).path("version").longValue()).isOne();
            error(send(client, owner, "DELETE", target, version(1)), 409, "VIDEO_CONTENT_MULTIPLE_PROJECTS");
            error(send(client, owner, "DELETE", target + "/projects/" + first, version(1)),
                    409, "PRIMARY_PROJECT_UNLINK_FORBIDDEN");
            error(send(client, owner, "PATCH", target, "{\"title\":null,\"expectedVersion\":1}"), 400, "INVALID_INPUT_VALUE");
            JsonNode primary = data(send(client, owner, "PATCH", target + "/primary-project", """
                    {"expectedVersion":1,"primaryProjectId":%d,"changeReasonType":"MERGED","changeReason":" Combined "}
                    """.formatted(second)), 200);
            assertThat(primary.path("version").longValue()).isEqualTo(2);
            assertThat(primary.path("primaryProjectId").longValue()).isEqualTo(second);
            assertThat(primary.path("primaryProjectHistory").path(1).path("reason").stringValue()).isEqualTo("Combined");
            JsonNode viewerVideo = data(send(client, viewer, "GET", projectPath(first), null), 200).path("videoContents").path(0);
            assertThat(viewerVideo.path("primaryProjectId").isNull()).isTrue();
            assertThat(viewerVideo.path("connectedProjectIds").size()).isOne();
            assertThat(viewerVideo.path("connectedProjectCount").intValue()).isEqualTo(2);
            assertThat(viewerVideo.path("primaryProjectHistory").size()).isOne();
            data(send(client, owner, "PATCH", projectPath(second), "{\"expectedVersion\":0,\"status\":\"UPLOADED\"}"), 200);
            String archive = projectPath(second) + "/archive";
            data(send(client, owner, "POST", archive, version(1)), 200);
            JsonNode archived = data(send(client, owner, "GET", target + "/project-candidates?sourceProjectId=" + second, null), 200);
            assertThat(archived.path("items").size()).isZero();
            assertThat(archived.path("connectedProjects").path(0).path("canManage").booleanValue()).isFalse();
            error(send(client, owner, "PATCH", target + "/primary-project", """
                    {"expectedVersion":2,"primaryProjectId":%d,"changeReasonType":"OTHER"}
                    """.formatted(first)), 409, "ARCHIVED_PROJECT_VIDEO_CONTENT_CHANGE_FORBIDDEN");
            data(send(client, owner, "DELETE", archive, version(2)), 200);
            assertThat(data(send(client, owner, "DELETE", target + "/projects/" + first, version(2)), 200)
                    .path("version").longValue()).isEqualTo(3);
            error(send(client, owner, "DELETE", target, version(2)), 409, "VIDEO_CONTENT_VERSION_CONFLICT");
            assertThat(data(send(client, owner, "DELETE", target, version(3)), 200).path("videoContents").size()).isZero();
            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM video_content_primary_project_histories WHERE video_content_id = ?
                    """, Integer.class, id)).isZero();
            verifyNoInteractions(youtube);
        }
    }

    @Test
    void initialRegistrationIsAtomicAndDuplicateResponseOnlyLocatesVisibleProjects() throws Exception {
        Account owner = account();
        Account member = account();
        Team team = team(owner);
        membership(team.id(), member.id(), "MEMBER");
        try (HttpClient client = HttpClient.newHttpClient()) {
            long hidden = project(client, owner, team, "Confidential");
            long working = project(client, member, team, "Own video");
            String hiddenPath = projectPath(hidden) + "/video-contents";
            error(send(client, owner, "POST", hiddenPath, withPublication("https://youtube.com.invalid/watch?v=" + WATCH_ID)),
                    400, "INVALID_YOUTUBE_VIDEO");
            verifyNoInteractions(youtube);
            doThrow(new ApiException(ApiErrorCode.YOUTUBE_VIDEO_NOT_FOUND)).when(youtube).requirePublicVideo(OTHER_ID);
            error(send(client, owner, "POST", hiddenPath, withPublication(OTHER_ID)), 404, "YOUTUBE_VIDEO_NOT_FOUND");
            assertThat(data(send(client, owner, "GET", projectPath(hidden), null), 200).path("videoContents").size()).isZero();
            JsonNode added = data(send(client, owner, "POST", hiddenPath,
                    withPublication("https://m.youtube.com/watch?list=untouched&v=" + WATCH_ID)), 201);
            long id = added.path("videoContentId").longValue();
            JsonNode publication = added.path("publications").path(0);
            assertThat(added.path("version").longValue()).isZero();
            assertThat(publication.path("version").longValue()).isZero();
            assertThat(publication.path("channelId").longValue()).isEqualTo(team.channel());
            assertThat(publication.path("youtubeVideoUrl").stringValue()).endsWith(WATCH_ID);
            assertThat(publication.path("performance").isNull()).isTrue();
            assertThat(publication.path("statusHistory").path(0).path("toStatus").stringValue()).isEqualTo("CURRENT");
            assertThat(publication.path("statusHistory").path(0).path("fromStatus").isNull()).isTrue();
            error(send(client, owner, "DELETE", contentPath(id), version(0)), 409, "VIDEO_CONTENT_HAS_PUBLICATIONS");
            JsonNode obscured = error(send(client, member, "POST", projectPath(working) + "/video-contents",
                    withPublication("https://youtu.be/" + WATCH_ID)), 409, "DUPLICATE_YOUTUBE_VIDEO").path("data");
            assertThat(obscured.size()).isOne();
            assertThat(obscured.path("canAccess").booleanValue()).isFalse();
            JsonNode located = error(send(client, owner, "POST", projectPath(working) + "/video-contents",
                    withPublication(WATCH_ID)), 409, "DUPLICATE_YOUTUBE_VIDEO").path("data");
            assertThat(located.path("projectId").longValue()).isEqualTo(hidden);
            assertThat(located.path("videoContentId").longValue()).isEqualTo(id);
            assertThat(data(send(client, member, "POST", projectPath(working) + "/video-contents",
                    withPublication("DQw4w9WgXcQ")), 201).path("publications").path(0).path("youtubeVideoId").stringValue())
                    .isEqualTo("DQw4w9WgXcQ");
            verify(youtube).requirePublicVideo(WATCH_ID);
        }
    }

    @Test
    void replacementAndRestorationKeepVersionsHistoriesAndChannelIntegrity() throws Exception {
        Account owner = account();
        Team team = team(owner);
        long secondChannel = channel(team.id(), "Second channel");
        try (HttpClient client = HttpClient.newHttpClient()) {
            long projectId = project(client, owner, team, "Replacement");
            JsonNode start = data(send(client, owner, "POST", projectPath(projectId) + "/video-contents", withPublication(WATCH_ID)), 201);
            long contentId = start.path("videoContentId").longValue();
            long first = start.path("publications").path(0).path("publicationId").longValue();
            String registry = contentPath(contentId) + "/youtube-publications";
            JsonNode conflict = error(send(client, owner, "POST", registry, "{\"youtubeVideo\":\"" + OTHER_ID + "\"}"),
                    409, "CURRENT_PUBLICATION_EXISTS").path("data");
            assertThat(conflict.path("publicationId").longValue()).isEqualTo(first);
            assertThat(conflict.path("channelName").stringValue()).isEqualTo("Main channel");
            JsonNode replaced = data(send(client, owner, "POST", registry, """
                    {"youtubeVideo":"https://www.youtube.com/shorts/%s","supersedesPublicationId":%d,"supersedesPublicationVersion":0}
                    """.formatted(OTHER_ID, first)), 201);
            assertThat(replaced.path("version").longValue()).isZero();
            long second = replaced.path("publications").path(1).path("publicationId").longValue();
            JsonNode oldPost = replaced.path("publications").path(0);
            assertThat(oldPost.path("lifecycleStatus").stringValue()).isEqualTo("SUPERSEDED");
            assertThat(oldPost.path("supersededByPublicationId").longValue()).isEqualTo(second);
            assertThat(oldPost.path("version").longValue()).isOne();
            assertThat(replaced.path("publications").path(1).path("version").longValue()).isZero();
            error(send(client, owner, "PATCH", postPath(second), """
                    {"expectedVersion":0,"channelId":%d,"publishedAt":null}
                    """.formatted(secondChannel)), 409, "PUBLICATION_CHANNEL_CHANGE_HAS_PREDECESSORS");
            error(send(client, owner, "PATCH", postPath(first) + "/lifecycle", """
                    {"expectedVersion":0,"lifecycleStatus":"CURRENT"}
                    """), 409, "YOUTUBE_PUBLICATION_VERSION_CONFLICT");
            JsonNode restored = data(send(client, owner, "PATCH", postPath(first) + "/lifecycle", """
                    {"expectedVersion":1,"lifecycleStatus":"CURRENT","replaceCurrentPublicationId":%d,"replaceCurrentPublicationVersion":0}
                    """.formatted(second)), 200);
            assertThat(restored.path("publications").path(0).path("version").longValue()).isEqualTo(2);
            assertThat(restored.path("publications").path(0).path("supersededByPublicationId").isNull()).isTrue();
            assertThat(restored.path("publications").path(1).path("supersededByPublicationId").longValue()).isEqualTo(first);
            String removed = "{\"expectedVersion\":%d,\"lifecycleStatus\":\"REMOVED\",\"removalReason\":\"UNAVAILABLE\"}";
            assertThat(data(send(client, owner, "PATCH", postPath(first) + "/lifecycle", removed.formatted(2)), 200)
                    .path("publications").path(0).path("version").longValue()).isEqualTo(3);
            assertThat(data(send(client, owner, "PATCH", postPath(first) + "/lifecycle", removed.formatted(3)), 200)
                    .path("publications").path(0).path("version").longValue()).isEqualTo(3);
            JsonNode history = data(send(client, owner, "GET", postPath(first) + "/status-histories", null), 200);
            assertThat(history.size()).isEqualTo(4);
            assertThat(history.path(3).path("toRemovalReason").stringValue()).isEqualTo("UNAVAILABLE");
        }
    }

    @Test
    void checksReplacementBeforeExternalLookupAndAgainWhenSaving() throws Exception {
        Account owner = account();
        Team team = team(owner);
        try (HttpClient client = HttpClient.newHttpClient()) {
            long projectId = project(client, owner, team, "Replacement validation");
            JsonNode created = data(send(client, owner, "POST", projectPath(projectId) + "/video-contents",
                    withPublication(WATCH_ID)), 201);
            long publicationId = created.path("publications").path(0).path("publicationId").longValue();
            String endpoint = contentPath(created.path("videoContentId").longValue()) + "/youtube-publications";
            String confirmed = """
                    {"youtubeVideo":"%s","supersedesPublicationId":%d,"supersedesPublicationVersion":%d}
                    """;
            doThrow(new ApiException(ApiErrorCode.YOUTUBE_API_UNAVAILABLE)).when(youtube).requirePublicVideo(OTHER_ID);

            JsonNode conflict = error(send(client, owner, "POST", endpoint, "{\"youtubeVideo\":\"" + OTHER_ID + "\"}"),
                    409, "CURRENT_PUBLICATION_EXISTS").path("data");
            assertThat(conflict.size()).isEqualTo(5);
            assertThat(conflict.path("publicationId").longValue()).isEqualTo(publicationId);
            assertThat(conflict.path("version").longValue()).isZero();
            assertThat(conflict.path("channelId").longValue()).isEqualTo(team.channel());
            assertThat(conflict.path("channelName").stringValue()).isEqualTo("Main channel");
            assertThat(conflict.path("youtubeVideoId").stringValue()).isEqualTo(WATCH_ID);
            error(send(client, owner, "POST", endpoint, confirmed.formatted(OTHER_ID, publicationId + 1, 0)),
                    409, "INVALID_PUBLICATION_REPLACEMENT");
            error(send(client, owner, "POST", endpoint, confirmed.formatted(OTHER_ID, publicationId, 1)),
                    409, "YOUTUBE_PUBLICATION_VERSION_CONFLICT");
            verify(youtube, never()).requirePublicVideo(OTHER_ID);

            String validConfirmation = confirmed.formatted(OTHER_ID, publicationId, 0);
            error(send(client, owner, "POST", endpoint, validConfirmation), 503, "YOUTUBE_API_UNAVAILABLE");
            verify(youtube).requirePublicVideo(OTHER_ID);

            CountDownLatch checking = new CountDownLatch(1);
            CountDownLatch resume = new CountDownLatch(1);
            doAnswer(invocation -> {
                checking.countDown();
                assertThat(resume.await(8, TimeUnit.SECONDS)).isTrue();
                return null;
            }).when(youtube).requirePublicVideo(OTHER_ID);
            CompletableFuture<HttpResponse<String>> replacement = async(client, owner, "POST", endpoint, validConfirmation);
            assertThat(checking.await(8, TimeUnit.SECONDS)).isTrue();
            try {
                data(send(client, owner, "PATCH", postPath(publicationId),
                        "{\"expectedVersion\":0,\"publishedAt\":null}"), 200);
            } finally {
                resume.countDown();
            }
            error(replacement.get(10, TimeUnit.SECONDS), 409, "YOUTUBE_PUBLICATION_VERSION_CONFLICT");

            JsonNode publications = data(send(client, owner, "GET", projectPath(projectId), null), 200)
                    .path("videoContents").path(0).path("publications");
            assertThat(publications.size()).isOne();
            assertThat(publications.path(0).path("lifecycleStatus").stringValue()).isEqualTo("CURRENT");
            assertThat(publications.path(0).path("version").longValue()).isOne();
            assertThat(publications.path(0).path("statusHistory").size()).isOne();
        }
    }

    @Test
    void syncSharesProviderCallRetainsFailureHistoryRejectsStaleAndPurgesMetrics() throws Exception {
        Account owner = account();
        Team team = team(owner);
        try (HttpClient client = HttpClient.newHttpClient()) {
            long projectId = project(client, owner, team, "Performance");
            JsonNode created = data(send(client, owner, "POST", projectPath(projectId) + "/video-contents", withPublication(WATCH_ID)), 201);
            long postId = created.path("publications").path(0).path("publicationId").longValue();
            String endpoint = postPath(postId) + "/sync";
            CountDownLatch called = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            when(youtube.fetchMetrics(WATCH_ID)).thenAnswer(invocation -> {
                called.countDown();
                assertThat(release.await(8, TimeUnit.SECONDS)).isTrue();
                return new Metrics(500L, null, 0L);
            });
            CompletableFuture<HttpResponse<String>> one = async(client, owner, "POST", endpoint, null);
            assertThat(called.await(8, TimeUnit.SECONDS)).isTrue();
            CompletableFuture<HttpResponse<String>> two = async(client, owner, "POST", endpoint, null);
            release.countDown();
            JsonNode success = data(one.get(10, TimeUnit.SECONDS), 200);
            assertThat(data(two.get(10, TimeUnit.SECONDS), 200)).isEqualTo(success);
            assertThat(data(send(client, owner, "POST", endpoint, null), 200)).isEqualTo(success);
            assertThat(success.path("likeCount").isNull()).isTrue();
            assertThat(success.path("commentCount").longValue()).isZero();
            verify(youtube).fetchMetrics(WATCH_ID);
            jdbc.update("""
                    UPDATE video_performances SET last_success_at = TIMESTAMPADD(SECOND, -70, UTC_TIMESTAMP())
                    WHERE publication_id = ?
                    """, postId);
            doThrow(new ApiException(ApiErrorCode.YOUTUBE_VIDEO_NOT_FOUND)).when(youtube).fetchMetrics(WATCH_ID);
            error(send(client, owner, "POST", endpoint, null), 404, "YOUTUBE_VIDEO_NOT_FOUND");
            JsonNode live = data(send(client, owner, "GET", projectPath(projectId), null), 200)
                    .path("videoContents").path(0).path("publications").path(0);
            assertThat(live.path("lifecycleStatus").stringValue()).isEqualTo("CURRENT");
            assertThat(live.path("version").longValue()).isZero();
            assertThat(live.path("performance").path("viewCount").longValue()).isEqualTo(500);
            assertThat(live.path("performance").path("syncStatus").stringValue()).isEqualTo("ERROR");
            CountDownLatch staleCalled = new CountDownLatch(1);
            CountDownLatch staleRelease = new CountDownLatch(1);
            doAnswer(invocation -> {
                staleCalled.countDown();
                assertThat(staleRelease.await(8, TimeUnit.SECONDS)).isTrue();
                return new Metrics(900L, 10L, 5L);
            }).when(youtube).fetchMetrics(WATCH_ID);
            CompletableFuture<HttpResponse<String>> stale = async(client, owner, "POST", endpoint, null);
            assertThat(staleCalled.await(8, TimeUnit.SECONDS)).isTrue();
            data(send(client, owner, "PATCH", postPath(postId),
                    "{\"expectedVersion\":0,\"publishedAt\":\"2026-12-10T16:00:00+09:00\"}"), 200);
            staleRelease.countDown();
            error(stale.get(10, TimeUnit.SECONDS), 409, "YOUTUBE_PUBLICATION_VERSION_CONFLICT");
            verify(youtube, times(3)).fetchMetrics(WATCH_ID);
            assertThat(jdbc.queryForObject("SELECT view_count FROM video_performances WHERE publication_id = ?", Long.class, postId))
                    .isEqualTo(500);
            jdbc.update("""
                    UPDATE video_performances SET last_success_at = TIMESTAMPADD(DAY, -31, UTC_TIMESTAMP())
                    WHERE publication_id = ?
                    """, postId);
            JsonNode expired = data(send(client, owner, "GET", projectPath(projectId), null), 200)
                    .path("videoContents").path(0).path("publications").path(0).path("performance");
            assertThat(expired.path("viewCount").isNull()).isTrue();
            assertThat(expired.path("lastSuccessAt").isNull()).isTrue();
            retention.clearExpiredMetrics();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM video_performances WHERE publication_id = ? AND view_count IS NULL"
                    + " AND last_success_at IS NULL AND last_attempted_at IS NOT NULL AND sync_status = 'ERROR'", Integer.class, postId)).isOne();
        }
    }

    private long project(HttpClient client, Account owner, Team team, String title) throws Exception {
        return data(send(client, owner, "POST", "/workspaces/" + team.id() + "/projects", """
                {"title":"%s","channelId":%d,"defaultVideoType":"LONG"}
                """.formatted(title, team.channel())), 201).path("projectInfo").path("projectId").longValue();
    }

    private Account account() throws Exception {
        long id = IDS.getAndIncrement();
        jdbc.update("INSERT INTO users (user_id, email, name, created_at) VALUES (?, ?, 'Producer', UTC_TIMESTAMP())",
                id, "video-" + id + "@example.test");
        jdbc.update("INSERT INTO user_policy_consents (user_id, policy_version, accepted_at) VALUES (?, 'test-v1', UTC_TIMESTAMP(3))", id);
        String issuance = issuances.prepare(InetAddress.getByName("192.0.2.153"));
        return new Account(id, sessions.issue(issuance, sessions.captureReplacement(null), id, "EMAIL_PASSWORD"));
    }

    private Team team(Account owner) {
        long id = IDS.getAndIncrement();
        jdbc.update("INSERT INTO workspaces (workspace_id, name, is_deleted, created_at) VALUES (?, 'Production', FALSE, UTC_TIMESTAMP())", id);
        membership(id, owner.id(), "OWNER");
        return new Team(id, channel(id, "Main channel"));
    }

    private long channel(long workspace, String name) {
        long id = IDS.getAndIncrement();
        jdbc.update("""
                INSERT INTO channels (channel_id, workspace_id, name, integration_status, is_active, created_at)
                VALUES (?, ?, ?, 'MANUAL', TRUE, UTC_TIMESTAMP())
                """, id, workspace, name);
        return id;
    }

    private long membership(long workspace, long user, String role) {
        long id = IDS.getAndIncrement();
        jdbc.update("""
                INSERT INTO workspace_members (workspace_member_id, workspace_id, user_id, workspace_role, status, joined_at, created_at)
                VALUES (?, ?, ?, ?, 'ACTIVE', UTC_TIMESTAMP(), UTC_TIMESTAMP())
                """, id, workspace, user, role);
        return id;
    }

    private HttpResponse<String> send(HttpClient client, Account actor, String method, String target, String body) throws Exception {
        return client.send(request(actor, method, target, body), HttpResponse.BodyHandlers.ofString());
    }

    private CompletableFuture<HttpResponse<String>> async(HttpClient client, Account actor, String method, String target, String body) {
        return client.sendAsync(request(actor, method, target, body), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest request(Account actor, String method, String target, String body) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api" + target))
                .timeout(Duration.ofSeconds(12)).header("Authorization", "Bearer " + actor.session().accessToken());
        if (body != null) {
            builder.header("Content-Type", "application/json");
        }
        return builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private JsonNode data(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        return json.readTree(response.body()).path("data");
    }

    private JsonNode error(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        JsonNode result = json.readTree(response.body());
        assertThat(result.path("errorCode").stringValue()).isEqualTo(code);
        return result;
    }

    private static String withPublication(String video) {
        return """
                {"title":"Recorded cut","videoType":"LONG","initialPublication":{"youtubeVideo":"%s","publishedAt":"2026-12-09T17:30:00+09:00"}}
                """.formatted(video);
    }

    private static String version(long number) {
        return "{\"expectedVersion\":" + number + "}";
    }

    private static String contentPath(long id) {
        return "/video-contents/" + id;
    }

    private static String projectPath(long id) {
        return "/projects/" + id;
    }

    private static String postPath(long id) {
        return "/youtube-publications/" + id;
    }

    private record Account(long id, SessionGrant session) {
    }

    private record Team(long id, long channel) {
    }
}
