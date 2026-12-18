package com.yms.auth.dto;

import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

/** 이메일·Google 가입에서 소수나 문자열이 다른 초대 번호로 자동 변환되지 않도록 합니다. */
public final class InvitationIdDeserializer extends ValueDeserializer<Long> {
    /** 초대 ID의 형식만 검사하며 수신자와 대기 상태는 메일 발급 시 확인합니다. */
    @Override
    public Long deserialize(JsonParser parser, DeserializationContext context) throws JacksonException {
        if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
            return context.reportInputMismatch(Long.class, "Expected a JSON integer.");
        }
        return parser.getLongValue();
    }
}
