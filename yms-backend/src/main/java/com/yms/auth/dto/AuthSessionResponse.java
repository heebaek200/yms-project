package com.yms.auth.dto;

import java.time.Instant;
import java.util.List;

import com.yms.user.entity.UserRoleName;

/** 로그인과 세션 복원에서 현재 사용자 및 탭의 인증 정보를 반환합니다. */
public record AuthSessionResponse(long userId, String email, String name, List<UserRoleName> roles,
                                  String sessionContext, String accessToken, String tokenType,
                                  Instant accessTokenExpiresAt, boolean profileSetupRequired,
                                  boolean policyConsentRequired) {

    /** 인증 정보와 개인정보가 진단 문자열에 남지 않도록 합니다. */
    @Override
    public String toString() {
        return "AuthSessionResponse";
    }
}
