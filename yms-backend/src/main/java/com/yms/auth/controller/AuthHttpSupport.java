package com.yms.auth.controller;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.Enumeration;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.response.ApiResponse;
import com.yms._core.security.PolicyConsentService;
import com.yms.auth.dto.AuthSessionResponse;
import com.yms.auth.service.SessionGrant;
import com.yms.user.service.UserProfileService;
import com.yms.user.service.UserProfileService.SessionProfile;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

/** 여러 인증 경로에서 서버 세션 쿠키와 동일한 로그인 응답을 구성합니다. */
@Component
public class AuthHttpSupport {
    private static final String COOKIE_NAME = "yms_session";

    private final UserProfileService profiles;
    private final PolicyConsentService policy;

    /** 현재 사용자와 적용 중인 정책 상태를 로그인 데이터에 연결합니다. */
    public AuthHttpSupport(UserProfileService profiles, PolicyConsentService policy) {
        this.profiles = profiles;
        this.policy = policy;
    }

    /** 로그인 완료 또는 복원된 세션의 공통 응답 데이터를 구성합니다. */
    public AuthSessionResponse response(SessionGrant grant) {
        SessionProfile profile = profiles.sessionProfile(grant.userId());
        return new AuthSessionResponse(profile.userId(), profile.email(), profile.name(), profile.roles(),
                grant.sessionContext(), grant.accessToken(), "Bearer", grant.accessTokenExpiresAt(),
                profile.profileSetupRequired(), !policy.acceptedCurrent(grant.userId()));
    }

    /** 새 세션을 발급한 인증 응답에 범위와 수명이 제한된 쿠키를 포함합니다. */
    public ResponseEntity<ApiResponse<AuthSessionResponse>> issued(SessionGrant grant, HttpStatus status) {
        ResponseCookie cookie = ResponseCookie.from(COOKIE_NAME, grant.browserCookie())
                .httpOnly(true).secure(true).sameSite("Lax").path("/api/auth").maxAge(Duration.ofHours(8)).build();
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, cookie.toString()).body(ApiResponse.success(response(grant)));
    }

    /** 하나의 서버 세션 쿠키를 반환하고 값이 두 개 이상이면 요청을 거절합니다. */
    public static String sessionCookie(HttpServletRequest request) {
        return cookie(request, COOKIE_NAME);
    }

    /** 이름이 일치하는 하나의 인증 쿠키를 읽고 중복된 값은 거절합니다. */
    public static String cookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        String cookie = null;
        for (Cookie entry : cookies) {
            if (name.equals(entry.getName())) {
                if (cookie != null) {
                    throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
                }
                cookie = entry.getValue();
            }
        }
        return cookie;
    }

    /** 선택적인 단일 인증 헤더를 읽고 중복된 값은 거절합니다. */
    public static String header(HttpServletRequest request, String name) {
        Enumeration<String> values = request.getHeaders(name);
        if (!values.hasMoreElements()) {
            return null;
        }
        String value = values.nextElement();
        if (values.hasMoreElements()) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        return value;
    }

    /** 서블릿 컨테이너가 확인한 접속 주소를 인증 요청 제한에 사용합니다. */
    public static InetAddress clientIp(HttpServletRequest request) {
        try {
            return InetAddress.getByName(request.getRemoteAddr());
        } catch (UnknownHostException exception) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
    }
}
