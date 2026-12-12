package com.yms.support;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import com.yms.auth.service.SessionGrant;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** 실제 테스트 서버에 인증된 JSON 요청을 보내고 응답 상태와 본문을 확인합니다. */
public final class ApiTestClient implements AutoCloseable {
    private final HttpClient client = HttpClient.newHttpClient();
    private final int port;
    private final JsonMapper json;

    /** 무작위 포트로 구동한 테스트 서버와 애플리케이션 JSON 매퍼를 사용합니다. */
    public ApiTestClient(int port, JsonMapper json) {
        this.port = port;
        this.json = json;
    }

    /** 현재 테스트 세션의 Bearer 인증을 적용합니다. */
    public HttpResponse<String> send(SessionGrant session, String method, String path, String body)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer " + session.accessToken());
        HttpRequest.BodyPublisher payload = HttpRequest.BodyPublishers.noBody();
        if (body != null) {
            request.header("Content-Type", "application/json");
            payload = HttpRequest.BodyPublishers.ofString(body);
        }
        return client.send(request.method(method, payload).build(), HttpResponse.BodyHandlers.ofString());
    }

    /** 기대한 HTTP 상태를 확인하고 공통 응답 본문을 반환합니다. */
    public JsonNode body(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        return json.readTree(response.body());
    }

    /** 요청을 보내고 기대한 상태의 전체 JSON 본문을 반환합니다. */
    public JsonNode request(SessionGrant session, String method, String path, String content, int status)
            throws IOException, InterruptedException {
        return body(send(session, method, path, content), status);
    }

    /** 성공 응답의 업무 데이터 필드를 반환합니다. */
    public JsonNode data(HttpResponse<String> response, int status) {
        return body(response, status).path("data");
    }

    /** 업무 오류의 HTTP 상태와 공개 오류 코드를 함께 확인합니다. */
    public void error(HttpResponse<String> response, int status, String code) {
        assertThat(body(response, status).path("errorCode").stringValue()).isEqualTo(code);
    }

    @Override
    public void close() {
        client.close();
    }
}
