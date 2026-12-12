package com.yms._core.validation;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import tools.jackson.databind.JsonNode;

/** 선택 필드의 생략·null과 실제 입력 형식을 구분해 검증한다. */
public final class ApiInput {
    private ApiInput() {
    }

    /** 문자 길이가 제한 범위 안인 필수 문자열을 정리해 반환한다. */
    public static String requiredText(JsonNode value, int maximumLength) {
        String result = optionalText(value, maximumLength);
        if (result == null) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        return result;
    }

    /** 선택 문자열을 정리하고 생략·null·공백만 있는 입력은 null로 반환한다. */
    public static String optionalText(JsonNode value, int maximumLength) {
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isString()) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        String result = value.stringValue().trim();
        if (result.codePointCount(0, result.length()) > maximumLength) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        return result.isEmpty() ? null : result;
    }

    /** JSON Boolean 값을 반환하며 문자열·숫자·null의 암시적 변환은 허용하지 않는다. */
    public static boolean requiredBoolean(JsonNode value) {
        if (value == null || !value.isBoolean()) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        return value.booleanValue();
    }

    /** 활성 항목만 볼지 해석한다. 생략하면 활성 항목만 반환한다. */
    public static boolean activeOnly(String value) {
        if (value == null || "true".equalsIgnoreCase(value)) {
            return true;
        }
        if ("false".equalsIgnoreCase(value)) {
            return false;
        }
        throw new ApiException(ApiErrorCode.INVALID_FILTER_OPTION);
    }
}
