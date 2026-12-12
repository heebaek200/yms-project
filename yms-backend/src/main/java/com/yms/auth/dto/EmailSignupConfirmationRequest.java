package com.yms.auth.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.hibernate.validator.constraints.CodePointLength;
import tools.jackson.databind.annotation.JsonDeserialize;

/** 메일의 확인 토큰과 사용자 정보를 사용하는 가입 완료 요청입니다. */
public record EmailSignupConfirmationRequest(
        @JsonDeserialize(using = AuthTextDeserializer.class) @NotNull @Size(min = 43, max = 43) String token,
        @JsonDeserialize(using = AuthTextDeserializer.class) @NotNull @CodePointLength(min = 2, max = 50) String name,
        @JsonDeserialize(using = AuthTextDeserializer.class) @NotNull String password) {
    /** 사용자 이름은 양끝 공백을 제거하고 가입 자격 증명은 그대로 유지합니다. */
    public EmailSignupConfirmationRequest {
        name = name == null ? null : name.trim();
    }

    /** 토큰, 이름과 비밀번호를 진단 문자열에 포함하지 않습니다. */
    @Override
    public String toString() {
        return "EmailSignupConfirmationRequest";
    }
}
