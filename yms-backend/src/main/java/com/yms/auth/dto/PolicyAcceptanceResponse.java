package com.yms.auth.dto;

import java.time.Instant;

/** 사용자가 해당 정책 버전에 처음 동의한 결과를 반환한다. */
public record PolicyAcceptanceResponse(String policyVersion, Instant acceptedAt) {
}
