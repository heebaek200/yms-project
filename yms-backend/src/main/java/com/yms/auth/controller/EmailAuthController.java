package com.yms.auth.controller;

import com.yms._core.response.ApiResponse;
import com.yms.auth.dto.AuthSessionResponse;
import com.yms.auth.dto.EmailLoginRequest;
import com.yms.auth.dto.EmailSignupConfirmationRequest;
import com.yms.auth.dto.EmailSignupRequest;
import com.yms.auth.service.EmailAuthService;
import com.yms.auth.service.SessionGrant;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 이메일 가입과 비밀번호 로그인의 HTTP 계약을 제공합니다. */
@RestController
@RequestMapping(path = "/api/auth", consumes = MediaType.APPLICATION_JSON_VALUE)
public class EmailAuthController {
    private static final String ISSUANCE = "X-YMS-Session-Issuance";
    private static final String SIGNUP_ACCEPTED = "입력한 주소에서 가입 확인 메일을 확인해 주세요.";

    private final EmailAuthService auth;
    private final AuthHttpSupport http;

    /** 이메일 인증과 공통 세션 응답을 연결합니다. */
    public EmailAuthController(EmailAuthService auth, AuthHttpSupport http) {
        this.auth = auth;
        this.http = http;
    }

    /** 가입용 이메일 확인을 접수하고 주소의 가입 여부와 무관하게 같은 응답을 보냅니다. */
    @PostMapping("/signup")
    public ResponseEntity<ApiResponse<Void>> signup(@Valid @RequestBody EmailSignupRequest input,
            HttpServletRequest request) {
        auth.requestSignup(input.email(), input.invitationId(), AuthHttpSupport.clientIp(request));
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.success(SIGNUP_ACCEPTED, null));
    }

    /** 이메일 소유를 확인한 계정을 생성한 뒤 브라우저의 새 세션을 발급합니다. */
    @PostMapping("/signup/confirm")
    public ResponseEntity<ApiResponse<AuthSessionResponse>> confirm(
            @Valid @RequestBody EmailSignupConfirmationRequest input, HttpServletRequest request) {
        SessionGrant grant = auth.confirmSignup(input.token(), input.name(), input.password(),
                AuthHttpSupport.header(request, ISSUANCE), AuthHttpSupport.sessionCookie(request),
                AuthHttpSupport.clientIp(request));
        return http.issued(grant, HttpStatus.CREATED);
    }

    /** 이메일과 비밀번호가 유효하면 브라우저의 로그인 세션을 발급합니다. */
    @PostMapping("/login")
    public ResponseEntity<ApiResponse<AuthSessionResponse>> login(@Valid @RequestBody EmailLoginRequest input,
            HttpServletRequest request) {
        SessionGrant grant = auth.login(input.email(), input.password(), AuthHttpSupport.header(request, ISSUANCE),
                AuthHttpSupport.sessionCookie(request), AuthHttpSupport.clientIp(request));
        return http.issued(grant, HttpStatus.OK);
    }
}
