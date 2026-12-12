package com.yms._core.response;

import com.fasterxml.jackson.annotation.JsonInclude;

/** 정상적으로 처리한 API의 응답 데이터와 선택적인 사용자 안내를 담는다. */
public record ApiResponse<T>(boolean success, @JsonInclude(JsonInclude.Include.NON_NULL) String message, T data) {

    /** 별도의 안내가 필요 없는 성공 응답을 만든다. */
    public static <T> ApiResponse<T> success(T data) {
        return success(null, data);
    }

    /** 사용자 안내를 포함하는 성공 응답을 만든다. */
    public static <T> ApiResponse<T> success(String message, T data) {
        return new ApiResponse<>(true, message, data);
    }
}
