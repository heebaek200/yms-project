package com.yms.auth.dto;

/** 공개 정책 문서의 현재 버전과 경로를 제공한다. */
public record PolicyResponse(String policyVersion, String termsPath, String privacyPath) {
}
