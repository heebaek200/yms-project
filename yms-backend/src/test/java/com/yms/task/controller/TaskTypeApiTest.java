package com.yms.task.controller;

import java.net.InetAddress;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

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
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "yms.test.api=task-catalog")
@Import(MysqlTestConfiguration.class)
@Sql(scripts = "/db/fixtures/foundation.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@Sql(statements = """
        INSERT INTO user_policy_consents (user_id, policy_version, accepted_at)
        VALUES (101, 'test-v1', CURRENT_TIMESTAMP(3))
             , (102, 'test-v1', CURRENT_TIMESTAMP(3))
             , (103, 'test-v1', CURRENT_TIMESTAMP(3));
        """, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class TaskTypeApiTest {
    private static final String WORKSPACE = "/api/workspaces/201";
    private static final String TYPES = WORKSPACE + "/task-types";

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
    void taskTypesUseGeneratedNameKeyAndPreserveHistoricalReferences() throws Exception {
        SessionGrant owner = session(101L);
        try (ApiTestClient client = new ApiTestClient(port, json)) {
            long plain = client.data(client.send(owner, "POST", TYPES, """
                    {"name":"  Cafe  "}
                    """), 201).path("taskTypeId").longValue();
            client.data(client.send(owner, "POST", TYPES, """
                    {"name":"Caf\u00e9"}
                    """), 201);
            client.error(client.send(owner, "POST", TYPES, """
                    {"name":"cAFE"}
                    """), 409, "TASK_TYPE_NAME_DUPLICATED");
            JsonNode inactive = client.data(client.send(owner, "PATCH", TYPES + "/" + plain, """
                    {"active":false}
                    """), 200);
            assertThat(inactive.path("name").stringValue()).isEqualTo("Cafe");
            assertThat(inactive.path("active").booleanValue()).isFalse();
            client.error(client.send(owner, "POST", TYPES, """
                    {"name":" cafe "}
                    """), 409, "INACTIVE_TASK_TYPE_NAME_DUPLICATED");
            client.error(client.send(owner, "PATCH", TYPES + "/" + plain, """
                    {"name":"Caf\u00e9"}
                    """), 409, "TASK_TYPE_NAME_DUPLICATED");
            client.error(client.send(owner, "PATCH", TYPES + "/" + plain, """
                    {"active":null}
                    """), 400, "INVALID_INPUT_VALUE");
            client.data(client.send(owner, "PATCH", TYPES + "/" + plain, """
                    {"name":"cAFE","active":true}
                    """), 200);
            client.data(client.send(owner, "DELETE", TYPES + "/" + plain, null), 200);

            jdbc.update("""
                    UPDATE project_tasks
                       SET deleted_by_member_id = 301
                         , deleted_at = CURRENT_TIMESTAMP
                     WHERE task_type_id = 701
                    """);
            client.error(client.send(owner, "DELETE", TYPES + "/701", null), 409, "TASK_TYPE_IN_USE");
        }
    }

    @Test
    void keepsTaskTypesReadableForMembersAndProtectsUpdates() throws Exception {
        SessionGrant member = session(102L);
        SessionGrant outsider = session(103L);
        try (ApiTestClient client = new ApiTestClient(port, json)) {
            client.data(client.send(member, "GET", TYPES, null), 200);
            client.error(client.send(member, "GET", TYPES + "?activeOnly=invalid", null), 400, "INVALID_FILTER_OPTION");
            client.error(client.send(member, "POST", TYPES, """
                    {"name":"Unauthorized"}
                    """), 403, "FORBIDDEN_WORKSPACE_ADMIN");
            client.error(client.send(outsider, "PATCH", TYPES + "/701", """
                    {"active":false}
                    """), 403, "FORBIDDEN_WORKSPACE_ACCESS");
        }
    }

    @Test
    void workspaceCreationProvisionsDefaultsAndCompetingAdministratorsCannotDuplicateThem() throws Exception {
        SessionGrant owner = session(101L);
        SessionGrant administrator = session(102L);
        try (ApiTestClient client = new ApiTestClient(port, json); ExecutorService executor = Executors.newFixedThreadPool(2)) {
            long workspaceId = client.data(client.send(owner, "POST", "/api/workspaces", """
                    {"name":"Catalog Workspace"}
                    """), 201).path("workspaceId").longValue();
            String endpoint = "/api/workspaces/" + workspaceId + "/task-types";
            JsonNode defaults = client.data(client.send(owner, "GET", endpoint, null), 200);
            assertThat(defaults.path(0).path("name").stringValue()).isEqualTo("가편집");
            assertThat(defaults.path(1).path("name").stringValue()).isEqualTo("종합 편집");
            assertThat(defaults.path(2).path("name").stringValue()).isEqualTo("자막");
            assertThat(defaults.path(3).path("name").stringValue()).isEqualTo("썸네일");

            jdbc.update("""
                    INSERT INTO workspace_members (workspace_id, user_id, workspace_role, status, joined_at, created_at)
                    VALUES (?, 102, 'ADMIN', 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                    """, workspaceId);
            CountDownLatch start = new CountDownLatch(1);
            Future<HttpResponse<String>> first = executor.submit(() -> {
                start.await();
                return client.send(owner, "POST", endpoint, "{\"name\":\"Color pass\"}");
            });
            Future<HttpResponse<String>> second = executor.submit(() -> {
                start.await();
                return client.send(administrator, "POST", endpoint, "{\"name\":\"color PASS\"}");
            });
            start.countDown();
            HttpResponse<String> firstResult = first.get(10, TimeUnit.SECONDS);
            HttpResponse<String> secondResult = second.get(10, TimeUnit.SECONDS);
            assertThat(List.of(firstResult.statusCode(), secondResult.statusCode())).containsExactlyInAnyOrder(201, 409);
            client.error(firstResult.statusCode() == 409 ? firstResult : secondResult, 409, "TASK_TYPE_NAME_DUPLICATED");
            client.error(client.send(owner, "DELETE", endpoint + "/701", null), 404, "TASK_TYPE_NOT_FOUND");
        }
    }

    private SessionGrant session(long userId) throws Exception {
        String issuance = issuances.prepare(InetAddress.getByName("192.0.2.55"));
        return sessions.issue(issuance, sessions.captureReplacement(null), userId, "EMAIL_PASSWORD");
    }
}
