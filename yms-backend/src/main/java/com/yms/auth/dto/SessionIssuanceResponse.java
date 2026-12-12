package com.yms.auth.dto;

/** 브라우저 인증 요청을 준비하는 일회용 발급 시도 토큰이다. */
public record SessionIssuanceResponse(String issuanceToken) {

    /** 발급 시도 토큰을 진단 문자열에 포함하지 않는다. */
    @Override
    public String toString() {
        return "SessionIssuanceResponse";
    }
}
