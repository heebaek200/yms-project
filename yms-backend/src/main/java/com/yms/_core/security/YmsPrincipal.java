package com.yms._core.security;

import java.security.Principal;

/** 전송 계층에 원문 인증 토큰 없이 인증 사용자의 정체성을 전달한다. */
public record YmsPrincipal(long userId, long sessionId, long accessTokenId) implements Principal {

    /** REST 및 WebSocket에서 사용할 안정적인 사용자 이름을 반환한다. */
    @Override
    public String getName() {
        return Long.toString(userId);
    }
}
