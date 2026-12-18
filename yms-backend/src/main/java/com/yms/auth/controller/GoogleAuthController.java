package com.yms.auth.controller;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.response.ApiResponse;
import com.yms._core.security.YmsPrincipal;
import com.yms.auth.dto.AuthSessionResponse;
import com.yms.auth.dto.AuthTextDeserializer;
import com.yms.auth.dto.InvitationIdDeserializer;
import com.yms.auth.service.GoogleAuthService;
import com.yms.auth.service.GoogleAuthService.Completion;
import com.yms.auth.service.GoogleAuthService.MailRequired;
import com.yms.auth.service.GoogleAuthService.Redirect;
import com.yms.auth.service.GoogleAuthService.SignedIn;
import com.yms.integration.google.GoogleOAuthAttemptService.StartedAttempt;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import java.net.URI;
import java.time.Duration;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.annotation.JsonDeserialize;

/** Google 로그인, 계정 연결과 외부 이메일 가입의 HTTP 경계를 제공합니다. */
@RestController
@RequestMapping("/api/auth/google")
public class GoogleAuthController {
    private static final String ATTEMPT_COOKIE = "yms_google_attempt";
    private static final String SIGNUP_COOKIE = "yms_google_signup";
    private static final String GOOGLE_PATH = "/api/auth/google";
    private static final String REVISION = "X-YMS-Auth-Revision";
    private static final String ISSUANCE = "X-YMS-Session-Issuance";

    private final GoogleAuthService google;
    private final AuthHttpSupport http;

    /** 공통 세션 응답과 Google 인증 업무 서비스를 연결합니다. */
    public GoogleAuthController(GoogleAuthService google, AuthHttpSupport http) {
        this.google = google;
        this.http = http;
    }

    /** 비로그인 브라우저에 OAuth 시도 쿠키와 시작 URL을 발급합니다. */
    @PostMapping("/start")
    public ResponseEntity<ApiResponse<GoogleStartResponse>> start(HttpServletRequest request) {
        StartedAttempt attempt = google.startLogin(AuthHttpSupport.sessionCookie(request),
                AuthHttpSupport.header(request, REVISION));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, googleCookie(ATTEMPT_COOKIE, attempt.browserCookie(),
                        Duration.ofMinutes(10)))
                .body(ApiResponse.success(new GoogleStartResponse(attempt.authorizationUrl(), attempt.attemptId())));
    }

    /** 현재 이메일 로그인 세션에 바인딩된 Google 연결을 시작합니다. */
    @PostMapping("/link")
    public ResponseEntity<ApiResponse<GoogleLinkResponse>> startLink(HttpServletRequest request,
            @AuthenticationPrincipal YmsPrincipal principal) {
        StartedAttempt attempt = google.startLink(AuthHttpSupport.sessionCookie(request), principal);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, googleCookie(ATTEMPT_COOKIE, attempt.browserCookie(),
                        Duration.ofMinutes(10)))
                .body(ApiResponse.success(new GoogleLinkResponse(attempt.authorizationUrl())));
    }

    /** 콜백 결과를 토큰이나 신원 데이터 없는 상대 경로로만 전달합니다. */
    @GetMapping("/callback")
    public ResponseEntity<Void> callback(HttpServletRequest request) {
        Redirect result;
        try {
            result = google.callback(AuthHttpSupport.sessionCookie(request), AuthHttpSupport.cookie(request, ATTEMPT_COOKIE),
                    queryValue(request, "state"), queryValue(request, "code"), queryValue(request, "error"));
        } catch (ApiException invalidRequest) {
            result = Redirect.LOGIN_FAILED;
        }
        return ResponseEntity.status(HttpStatus.SEE_OTHER).cacheControl(CacheControl.noStore())
                .location(URI.create(result.path())).build();
    }

    /** 탭의 시도 결과를 사용해 서버 세션 또는 외부 이메일 확인 쿠키를 발급합니다. */
    @PostMapping(path = "/complete", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<? extends ApiResponse<?>> complete(HttpServletRequest request,
            @Valid @RequestBody GoogleCompleteRequest body) {
        Completion result = google.complete(AuthHttpSupport.sessionCookie(request),
                AuthHttpSupport.cookie(request, ATTEMPT_COOKIE), AuthHttpSupport.cookie(request, SIGNUP_COOKIE),
                body.attemptId(), body.invitationId(), AuthHttpSupport.header(request, REVISION),
                AuthHttpSupport.header(request, ISSUANCE), AuthHttpSupport.clientIp(request));
        return switch (result) {
            case SignedIn signedIn -> http.issued(signedIn.session(), HttpStatus.OK);
            case MailRequired verification -> ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                    .header(HttpHeaders.SET_COOKIE, googleCookie(SIGNUP_COOKIE, verification.cookie().value(),
                            verification.cookie().maxAge()))
                    .body(ApiResponse.success(new GoogleMailResponse(true)));
        };
    }

    /** 브라우저에 바인딩된 이메일 링크로 가입을 마치고 확인 쿠키를 제거합니다. */
    @PostMapping(path = "/confirm-email", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<AuthSessionResponse>> confirmEmail(HttpServletRequest request,
            @RequestBody GoogleEmailConfirmationRequest body) {
        ResponseEntity<ApiResponse<AuthSessionResponse>> issued = http.issued(google.confirmEmail(
                AuthHttpSupport.sessionCookie(request), AuthHttpSupport.cookie(request, SIGNUP_COOKIE), body.token(),
                AuthHttpSupport.header(request, REVISION), AuthHttpSupport.header(request, ISSUANCE),
                AuthHttpSupport.clientIp(request)), HttpStatus.CREATED);
        return ResponseEntity.status(issued.getStatusCode()).headers(issued.getHeaders())
                .header(HttpHeaders.SET_COOKIE, googleCookie(SIGNUP_COOKIE, "", Duration.ZERO)).body(issued.getBody());
    }

    private static String queryValue(HttpServletRequest request, String name) {
        String[] values = request.getParameterValues(name);
        if (values == null) {
            return null;
        }
        if (values.length != 1) {
            throw new ApiException(ApiErrorCode.INVALID_GOOGLE_RESULT);
        }
        return values[0];
    }

    private static String googleCookie(String name, String value, Duration age) {
        return ResponseCookie.from(name, value).httpOnly(true).secure(true).sameSite("Lax")
                .path(GOOGLE_PATH).maxAge(age).build().toString();
    }

    /** Google 로그인 시작 응답에 포함하는 인증 URL과 탭 시도 식별자입니다. */
    public record GoogleStartResponse(String authorizationUrl, String attemptId) {
        /** 인증 공급자 URL과 시도 값을 진단 문자열에서 제외합니다. */
        @Override
        public String toString() {
            return "GoogleStartResponse";
        }
    }

    /** Google 계정 연결 시작의 인증 URL을 반환합니다. */
    public record GoogleLinkResponse(String authorizationUrl) {
        /** 인증 공급자 URL을 진단 문자열에서 제외합니다. */
        @Override
        public String toString() {
            return "GoogleLinkResponse";
        }
    }

    /** OAuth 시작 때 발급한 탭 시도를 지정합니다. */
    public record GoogleCompleteRequest(
            @JsonDeserialize(using = AuthTextDeserializer.class) String attemptId,
            @JsonDeserialize(using = InvitationIdDeserializer.class) @Positive Long invitationId) {
        /** 시도 값을 진단 문자열에서 제외합니다. */
        @Override
        public String toString() {
            return "GoogleCompleteRequest";
        }
    }

    /** 외부 주소의 이메일 확인이 필요하다는 접수 응답입니다. */
    public record GoogleMailResponse(boolean emailVerificationRequired) {
    }

    /** 메일 링크의 확인 토큰을 제출합니다. */
    public record GoogleEmailConfirmationRequest(@JsonDeserialize(using = AuthTextDeserializer.class) String token) {
        /** 확인 토큰을 진단 문자열에서 제외합니다. */
        @Override
        public String toString() {
            return "GoogleEmailConfirmationRequest";
        }
    }
}
