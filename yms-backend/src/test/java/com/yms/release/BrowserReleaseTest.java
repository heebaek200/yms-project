package com.yms.release;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.integration.mail.MailGateway;
import com.yms.integration.youtube.YouTubeClient;
import com.yms.support.MysqlTestConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

/** 격리된 MySQL과 실제 HTTP·WebSocket 서버에서 브라우저 업무 흐름을 검증한다. */
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1", "yms.web-origin=http://localhost:5179", "yms.policy-version=2026-12-18"
})
@Import(MysqlTestConfiguration.class)
@EnabledIfEnvironmentVariable(named = "YMS_BROWSER_TEST", matches = "true")
class BrowserReleaseTest {
    private static final Pattern LINK = Pattern.compile("http://localhost:5179/signup/confirm[^\\s]+");
    @LocalServerPort private int port;
    @MockitoBean private MailGateway mail;
    @MockitoBean private YouTubeClient youtube;

    @Test
    void desktopAndMobileShareTheReleaseWorkflow() throws Exception {
        when(youtube.fetchMetrics("public00001")).thenReturn(new YouTubeClient.Metrics(42L, 0L, null));
        when(youtube.fetchMetrics("offline0001")).thenThrow(new ApiException(ApiErrorCode.YOUTUBE_QUOTA_EXCEEDED));
        Process browser = new ProcessBuilder("node", "tests/browser/release.mjs", Integer.toString(port))
                .directory(Path.of("../yms-frontend").toFile()).inheritIO()
                .redirectInput(ProcessBuilder.Redirect.PIPE).start();
        try (var inbox = browser.outputWriter(StandardCharsets.UTF_8)) {
            // 가입 링크는 이 테스트의 자식 프로세스에만 전달한다. 파일과 로그에는 남기지 않는다.
            doAnswer(call -> {
                var link = LINK.matcher(call.<String>getArgument(2));
                if (link.find()) {
                    inbox.write(link.group() + "\n");
                    inbox.flush();
                }
                return null;
            }).when(mail).deliver(anyString(), anyString(), anyString(), anyString());
            assertThat(browser.waitFor(180, TimeUnit.SECONDS)).isTrue();
            assertThat(browser.exitValue()).isZero();
        } finally {
            browser.destroyForcibly();
        }
    }
}
