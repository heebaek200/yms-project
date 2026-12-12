package com.yms.auth.service;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;

/** 인증 토큰을 생성하고 엄격하게 해석하며 저장용 SHA-256 해시를 계산한다. */
public final class OpaqueTokens {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private OpaqueTokens() {
    }

    /** 지정한 바이트 수의 암호학적 난수를 반환한다. */
    public static byte[] randomBytes(int length) {
        byte[] bytes = new byte[length];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    /** 원시 값을 패딩 없는 Base64url 문자열로 인코딩한다. */
    public static String encode(byte[] bytes) {
        return ENCODER.encodeToString(bytes);
    }

    /** 길이가 일치하는 정규 인코딩만 해석하고 나머지 입력에는 null을 반환한다. */
    public static byte[] decodeOrNull(String value, int length) {
        int encodedLength = (length * 8 + 5) / 6;
        if (value == null || value.length() != encodedLength) {
            return null;
        }
        try {
            byte[] decoded = DECODER.decode(value);
            return decoded.length == length && encode(decoded).equals(value) ? decoded : null;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    /** 세션과 액세스 토큰에 저장할 고정 길이 해시를 반환한다. */
    public static byte[] hash(byte[] value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("The runtime must support SHA-256", exception);
        }
    }
}
