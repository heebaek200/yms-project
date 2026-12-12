package com.yms._core.error;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

import com.yms._core.response.ApiErrorResponse.FieldViolation;

/** 공개 오류 코드와 선택적인 재시도 대기 시간을 전달한다. */
public final class ApiException extends RuntimeException {
    private final ApiErrorCode code;
    private final Duration retryAfter;
    private final List<FieldViolation> errors;
    private final Object data;

    /** 사용자에게 반환할 오류 코드로 예외를 생성한다. */
    public ApiException(ApiErrorCode code) {
        this(code, null);
    }

    /** 사용자에게 반환할 오류 코드 및 재시도 대기 시간으로 예외를 생성한다. */
    public ApiException(ApiErrorCode code, Duration retryAfter) {
        this(code, retryAfter, null);
    }

    /** 오류 코드, 재시도 시각 및 응답에 포함할 수 있는 실패 필드를 한 번에 지정한다. */
    public ApiException(ApiErrorCode code, Duration retryAfter, List<FieldViolation> errors) {
        this(code, code.message(), retryAfter, errors, null);
    }

    private ApiException(ApiErrorCode code, String message, Duration retryAfter, List<FieldViolation> errors,
            Object data) {
        super(message);
        this.code = code;
        this.retryAfter = retryAfter;
        this.errors = errors == null || errors.isEmpty() ? null : List.copyOf(errors);
        this.data = data;
    }

    /** 계약에 정해진 업무 상황별 메시지로 오류를 생성한다. */
    public static ApiException withMessage(ApiErrorCode code, String message) {
        return new ApiException(code, message, null, null, null);
    }

    /** 현재 사용자가 열람할 권한이 있는 업무 충돌 정보를 포함한다. */
    public static ApiException withData(ApiErrorCode code, Object data) {
        return new ApiException(code, code.message(), null, null, data);
    }

    /** 응답에 포함할 수 있는 업무 충돌 정보가 없으면 null을 반환한다. */
    public Object data() {
        return data;
    }

    /** 공개할 실패 필드가 없으면 null을 반환한다. */
    public List<FieldViolation> errors() {
        return errors;
    }

    /** 사용자에게 반환할 오류 코드를 반환한다. */
    public ApiErrorCode code() {
        return code;
    }

    /** 재시도 대기 시간이 지정된 경우 초 단위로 올림하여 반환한다. */
    public Long retryAfterSeconds() {
        if (Objects.isNull(retryAfter)) {
            return null;
        }
        return Math.max(1, retryAfter.toSeconds() + (retryAfter.getNano() == 0 ? 0 : 1));
    }
}
