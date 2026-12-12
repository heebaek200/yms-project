package com.yms._core.error;

import java.util.List;
import java.util.Locale;

import com.yms._core.response.ApiErrorResponse;
import com.yms._core.response.ApiErrorResponse.FieldViolation;
import jakarta.validation.ConstraintViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** MVC 바인딩, 검증 및 공통 서비스 오류를 API 응답 계약에 맞게 변환한다. */
@RestControllerAdvice
public class ApiExceptionHandler {

    /** 알려진 업무 오류와 선택적 Retry-After를 반환한다. */
    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ApiErrorResponse> handleApiException(ApiException exception) {
        ResponseEntity.BodyBuilder response = jsonError(exception.code());
        Long retryAfter = exception.retryAfterSeconds();
        if (retryAfter != null) {
            response.header(HttpHeaders.RETRY_AFTER, retryAfter.toString());
        }
        ApiErrorCode code = exception.code();
        return response.body(new ApiErrorResponse(false, code.name(), exception.getMessage(), exception.errors(),
                exception.data()));
    }

    /** DTO 검증 오류를 필드별로 변환하고 비밀 입력을 응답에 포함하지 않는다. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleInvalidBody(MethodArgumentNotValidException exception) {
        List<FieldViolation> details = exception.getBindingResult().getFieldErrors().stream()
                .map(ApiExceptionHandler::fieldViolation)
                .toList();
        ApiErrorCode code = ApiErrorCode.INVALID_INPUT_VALUE;
        return jsonError(code).body(new ApiErrorResponse(false, code.name(), code.message(),
                details.isEmpty() ? null : details));
    }

    /** 파싱할 수 없는 본문과 형식에 맞지 않는 매개변수를 거부한다. */
    @ExceptionHandler({HttpMessageNotReadableException.class, ServletRequestBindingException.class,
            MethodArgumentTypeMismatchException.class, HandlerMethodValidationException.class,
            ConstraintViolationException.class})
    public ResponseEntity<ApiErrorResponse> handleInvalidInput() {
        return response(ApiErrorCode.INVALID_INPUT_VALUE);
    }

    /** 매핑되지 않은 API 경로에 공통 리소스 오류를 반환한다. */
    @ExceptionHandler({NoHandlerFoundException.class, NoResourceFoundException.class})
    public ResponseEntity<ApiErrorResponse> handleNotFound() {
        return response(ApiErrorCode.RESOURCE_NOT_FOUND);
    }

    /** 경로에서 지원하는 HTTP 메서드를 Allow에 표시한다. */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiErrorResponse> handleMethodNotSupported(HttpRequestMethodNotSupportedException exception) {
        ApiErrorCode code = ApiErrorCode.METHOD_NOT_ALLOWED;
        return jsonError(code).headers(exception.getHeaders()).body(ApiErrorResponse.of(code));
    }

    /** 지원하지 않는 미디어 유형을 공통 오류로 반환한다. */
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiErrorResponse> handleMediaTypeNotSupported() {
        return response(ApiErrorCode.UNSUPPORTED_MEDIA_TYPE);
    }

    private static FieldViolation fieldViolation(FieldError field) {
        String name = field.getField().toLowerCase(Locale.ROOT);
        boolean sensitive = name.contains("password") || name.contains("token") || name.contains("secret")
                || name.contains("credential") || name.contains("authorization") || name.contains("cookie");
        Object value = field.getRejectedValue();
        if (sensitive || (!(value instanceof String) && !(value instanceof Number) && !(value instanceof Boolean))) {
            value = null;
        }
        if (value instanceof String text && text.length() > 120) {
            value = null;
        }
        String reason = sensitive ? "필드 형식이 올바르지 않습니다." : field.getDefaultMessage();
        return new FieldViolation(field.getField(), value, reason);
    }

    private static ResponseEntity<ApiErrorResponse> response(ApiErrorCode code) {
        return jsonError(code).body(ApiErrorResponse.of(code));
    }

    private static ResponseEntity.BodyBuilder jsonError(ApiErrorCode code) {
        // API 오류는 클라이언트가 요청한 성공 응답 형식과 관계없이 공통 JSON 계약을 사용한다.
        return ResponseEntity.status(code.status()).contentType(MediaType.APPLICATION_JSON);
    }
}
