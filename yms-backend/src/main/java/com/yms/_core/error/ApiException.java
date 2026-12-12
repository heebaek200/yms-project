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
        super(code.message());
        this.code = code;
        this.retryAfter = retryAfter;
        this.errors = errors == null || errors.isEmpty() ? null : List.copyOf(errors);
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
