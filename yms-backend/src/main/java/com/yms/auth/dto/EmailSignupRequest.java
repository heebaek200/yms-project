package com.yms.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.annotation.JsonDeserialize;

/** 주소 소유를 확인할 가입 메일 요청입니다. */
public record EmailSignupRequest(
        @JsonDeserialize(using = AuthTextDeserializer.class) @NotBlank @Email @Size(max = 255) String email,
        @JsonDeserialize(using = InvitationIdDeserializer.class) @Positive Long invitationId) {

    /** 주소 양끝의 입력 공백을 제거한 뒤 형식을 검증할 수 있게 준비합니다. */
    public EmailSignupRequest {
        email = email == null ? null : email.strip();
    }

    /** 주소를 진단 문자열에 포함하지 않습니다. */
    @Override
    public String toString() {
        return "EmailSignupRequest";
    }
}
