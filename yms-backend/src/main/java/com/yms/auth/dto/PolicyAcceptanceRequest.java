package com.yms.auth.dto;

import java.util.regex.Pattern;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import tools.jackson.databind.JsonNode;

/** 사용자가 읽고 동의한 정책 문서의 버전이다. */
public record PolicyAcceptanceRequest(JsonNode policyVersion) {
    private static final Pattern VERSION = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,31}");

    /** 사용자가 제출한 버전의 JSON 타입과 허용 형식을 검증한다. */
    public String validatedVersion() {
        if (policyVersion == null || !policyVersion.isString()) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        String version = policyVersion.stringValue();
        if (!VERSION.matcher(version).matches()) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        return version;
    }
}
