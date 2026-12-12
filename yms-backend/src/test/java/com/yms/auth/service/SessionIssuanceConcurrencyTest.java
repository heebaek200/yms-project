package com.yms.auth.service;

import java.net.InetAddress;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.testcontainers.mysql.MySQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(SessionIssuanceConcurrencyTest.Database.class)
@Sql(scripts = "/db/fixtures/foundation.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class SessionIssuanceConcurrencyTest {
    @Autowired
    private SessionIssuanceService issuances;

    @Autowired
    private SessionService sessions;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void concurrentIssuanceAttemptsCommitOnlyOneSessionAndAccessToken() throws Exception {
        String issuance = issuances.prepare(InetAddress.getLoopbackAddress());
        long sessionsBefore = count("auth_sessions");
        long tokensBefore = count("auth_access_tokens");
        CyclicBarrier bothReady = new CyclicBarrier(2);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<Outcome> first = executor.submit(tryIssue(issuance, 101L, bothReady));
            Future<Outcome> second = executor.submit(tryIssue(issuance, 102L, bothReady));
            List<Outcome> outcomes = List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
            assertThat(outcomes.stream().map(Outcome::error).filter(error -> error != null).toList())
                    .containsExactly(ApiErrorCode.AUTH_SESSION_CHANGED);
            SessionGrant accepted = outcomes.stream().map(Outcome::grant).filter(grant -> grant != null).findFirst()
                    .orElseThrow();
            assertThat(sessions.authenticateBearer("Bearer " + accepted.accessToken()).userId())
                    .isEqualTo(accepted.userId());
        }
        assertThat(count("auth_sessions")).isEqualTo(sessionsBefore + 1);
        assertThat(count("auth_access_tokens")).isEqualTo(tokensBefore + 1);
    }

    private Callable<Outcome> tryIssue(String issuance, long userId, CyclicBarrier bothReady) {
        return () -> {
            bothReady.await(5, TimeUnit.SECONDS);
            try {
                return new Outcome(sessions.issue(issuance, sessions.captureReplacement(null),
                        userId, "EMAIL_PASSWORD"), null);
            } catch (ApiException failure) {
                return new Outcome(null, failure.code());
            }
        };
    }

    private long count(String table) {
        Long rows = jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
        return rows == null ? 0 : rows;
    }

    private record Outcome(SessionGrant grant, ApiErrorCode error) {
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Database {

        @Bean
        @ServiceConnection
        MySQLContainer mysql() {
            return new MySQLContainer("mysql:8.4").withDatabaseName("yms_concurrency_test");
        }
    }
}
