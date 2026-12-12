package com.yms._core.response;

import java.util.List;

import com.yms._core.error.ApiErrorCode;
import com.fasterxml.jackson.annotation.JsonInclude;

/** REST 오류 코드와 필요한 경우 입력 필드별 실패 설명을 담는다. */
public record ApiErrorResponse(boolean success, String errorCode, String message, List<FieldViolation> errors,
        @JsonInclude(JsonInclude.Include.NON_NULL) Object data) {

    /** 선택적인 업무 충돌 정보가 없는 일반 오류를 생성한다. */
    public ApiErrorResponse(boolean success, String errorCode, String message, List<FieldViolation> errors) {
        this(success, errorCode, message, errors, null);
    }

    /** 필드 관련 정보가 없는 오류 응답을 만든다. */
    public static ApiErrorResponse of(ApiErrorCode code) {
        return new ApiErrorResponse(false, code.name(), code.message(), null);
    }

    /** 허용된 입력값 정보와 실패 원인을 담는다. */
    public record FieldViolation(String field, Object value, String reason) {
    }
}
