package com.yms.auth.service;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonIgnore;

/** 브라우저 쿠키와 로그인 응답 DTO를 만들 때 사용하는 세션 발급 결과다. */
public record SessionGrant(long userId, String sessionContext, String accessToken, Instant accessTokenExpiresAt,
                           @JsonIgnore String browserCookie) {

    /** 진단 문자열에서 인증 토큰과 사용자 정보를 제외한다. */
    @Override
    public String toString() {
        return "SessionGrant";
    }
}
