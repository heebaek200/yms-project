package com.yms.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.annotation.JsonDeserialize;

/** 이메일과 비밀번호를 사용하는 로그인 요청입니다. */
public record EmailLoginRequest(
        @JsonDeserialize(using = AuthTextDeserializer.class) @NotBlank @Email @Size(max = 255) String email,
        @JsonDeserialize(using = AuthTextDeserializer.class) @NotNull String password) {
    /** 이메일의 양끝 공백은 제거하고 비밀번호 원문은 보존합니다. */
    public EmailLoginRequest {
        email = email == null ? null : email.strip();
    }

    /** 이메일과 비밀번호를 진단 문자열에 포함하지 않습니다. */
    @Override
    public String toString() {
        return "EmailLoginRequest";
    }
}
