package com.yms.integration.google;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import java.util.Locale;
import java.util.Map;

/** Holds the small subset of verified OIDC claims the application is allowed to retain. */
public record GoogleIdentity(String issuer, String subject, String email, String name, boolean ownsEmail) {

    /** Creates a Google identity from claims that Spring Security has already validated. */
    public static GoogleIdentity fromVerifiedClaims(Map<String, Object> claims) {
        String issuer = text(claims, "iss");
        String subject = text(claims, "sub");
        if (!SpringGoogleOidcClient.ISSUER.equals(issuer) || subject.isEmpty() || subject.length() > 255
                || subject.chars().anyMatch(character -> character < 33 || character > 126)) {
            throw new ApiException(ApiErrorCode.INVALID_GOOGLE_RESULT);
        }
        String email = text(claims, "email").strip().toLowerCase(Locale.ROOT);
        if (email.length() > 255 || email.lastIndexOf('@') < 1 || email.endsWith("@")) {
            email = "";
        }
        String name = text(claims, "name").strip();
        int nameLength = name.codePointCount(0, name.length());
        boolean authoritative = !email.isEmpty() && Boolean.TRUE.equals(claims.get("email_verified"))
                && (email.endsWith("@gmail.com") || !text(claims, "hd").isBlank());
        return new GoogleIdentity(issuer, subject, email, nameLength < 2 || nameLength > 50 ? "사용자" : name,
                authoritative);
    }

    private static String text(Map<String, Object> claims, String key) {
        Object value = claims.get(key);
        return value instanceof String text ? text : value == null ? "" : value.toString();
    }

    /** Omits the provider identifier and personal details from diagnostic output. */
    @Override
    public String toString() {
        return "GoogleIdentity[ownsEmail=" + ownsEmail + "]";
    }
}
