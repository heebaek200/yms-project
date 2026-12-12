package com.yms.auth.controller;

import com.yms._core.response.ApiResponse;
import com.yms.auth.dto.AuthSessionResponse;
import com.yms.auth.dto.SessionIssuanceResponse;
import com.yms.auth.service.SessionGrant;
import com.yms.auth.service.SessionIssuanceService;
import com.yms.auth.service.SessionService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 세션 발급의 준비와 정리, 복원과 로그아웃 API를 제공한다. */
@RestController
@RequestMapping("/api/auth")
public class SessionAuthController {
    private static final String ISSUANCE_HEADER = "X-YMS-Session-Issuance";
    private static final String CONTEXT_HEADER = "X-YMS-Session-Context";

    private final SessionService sessions;
    private final SessionIssuanceService issuances;
    private final AuthHttpSupport http;

    /** 세션 서비스와 인증 응답 작성기를 연결한다. */
    public SessionAuthController(SessionService sessions, SessionIssuanceService issuances, AuthHttpSupport http) {
        this.sessions = sessions;
        this.issuances = issuances;
        this.http = http;
    }

    /** 출처별 발급 한도를 적용하고 세션 발급 시도를 준비한다. */
    @PostMapping("/session-issuance")
    public ResponseEntity<ApiResponse<SessionIssuanceResponse>> prepareIssuance(HttpServletRequest request) {
        String token = issuances.prepare(AuthHttpSupport.clientIp(request));
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(new SessionIssuanceResponse(token)));
    }

    /** 발급 시도에 연결된 세션만 현재 쿠키와 비교해 정리한다. */
    @PostMapping("/session-issuance/resolve")
    public ResponseEntity<Void> resolveIssuance(HttpServletRequest request) {
        issuances.resolve(AuthHttpSupport.header(request, ISSUANCE_HEADER), AuthHttpSupport.sessionCookie(request));
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    /** 현재 서버 세션을 복원하고 같은 세션의 새 액세스 토큰을 반환한다. */
    @PostMapping("/session")
    public ResponseEntity<ApiResponse<AuthSessionResponse>> restore(HttpServletRequest request) {
        SessionGrant grant = sessions.restore(AuthHttpSupport.sessionCookie(request),
                AuthHttpSupport.header(request, CONTEXT_HEADER));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(http.response(grant)));
    }

    /** 요청을 시작한 탭과 쿠키의 세션 구분값이 일치할 때 세션을 폐기한다. */
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        sessions.logout(AuthHttpSupport.sessionCookie(request), AuthHttpSupport.header(request, CONTEXT_HEADER));
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
