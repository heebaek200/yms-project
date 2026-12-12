package com.yms.auth.dto;

import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.jdk.StringDeserializer;

/** 인증 요청의 문자열 필드가 숫자나 불리언에서 변환되지 않게 합니다. */
public final class AuthTextDeserializer extends StringDeserializer {
    /** JSON 문자열만 디코딩하며 다른 타입의 입력값은 오류 내용에 포함하지 않습니다. */
    @Override
    public String deserialize(JsonParser parser, DeserializationContext context) throws JacksonException {
        if (!parser.hasToken(JsonToken.VALUE_STRING)) {
            return context.reportInputMismatch(String.class, "Expected a JSON string.");
        }
        return parser.getString();
    }
}
