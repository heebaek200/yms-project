package com.yms._core.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.response.ApiErrorResponse;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** MVC에 도달하기 전에 반환되는 인증 실패를 동일한 JSON 구조로 작성한다. */
@Component
public final class ApiErrorWriter {
    private final JsonMapper mapper;

    /** 팀 공통 JSON 설정을 사용해 오류 응답을 구성한다. */
    public ApiErrorWriter(JsonMapper mapper) {
        this.mapper = mapper;
    }

    /** 상태, 캐시 금지와 오류 본문을 설정한다. */
    public void write(HttpServletResponse response, ApiErrorCode code) throws IOException {
        response.setStatus(code.status().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        mapper.writeValue(response.getOutputStream(), ApiErrorResponse.of(code));
    }
}
