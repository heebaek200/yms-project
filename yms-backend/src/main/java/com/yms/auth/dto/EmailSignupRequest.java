package com.yms.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

/** 주소 소유를 확인할 가입 메일 요청입니다. */
public record EmailSignupRequest(
        @JsonDeserialize(using = AuthTextDeserializer.class) @NotBlank @Email @Size(max = 255) String email,
        @JsonDeserialize(using = InvitationIdDeserializer.class) @Positive Long invitationId) {

    /** 소수나 문자열이 다른 초대 번호로 자동 변환되지 않도록 JSON 정수만 허용합니다. */
    static final class InvitationIdDeserializer extends ValueDeserializer<Long> {
        /** 초대 ID의 형식만 검사하며 초대 존재 여부는 메일 발급 시 확인합니다. */
        @Override
        public Long deserialize(JsonParser parser, DeserializationContext context) throws JacksonException {
            if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
                return context.reportInputMismatch(Long.class, "Expected a JSON integer.");
            }
            return parser.getLongValue();
        }
    }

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
