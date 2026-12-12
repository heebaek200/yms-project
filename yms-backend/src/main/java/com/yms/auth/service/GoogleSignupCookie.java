package com.yms.auth.service;

import com.yms.integration.google.GoogleIdentity;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Creates a browser secret reusable only for the same Google account. */
@Component
class GoogleSignupCookie {

    static final int COOKIE_BYTES = 64;
    private static final int RANDOM_BYTES = 32;
    private final SecretKeySpec key;

    GoogleSignupCookie(@Value("${AUTH_RATE_LIMIT_HMAC_KEY:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=}") String base64Key) {
        key = new SecretKeySpec(Base64.getDecoder().decode(base64Key), "HmacSHA256");
    }

    String reuseOrCreate(String existing, GoogleIdentity identity) {
        byte[] previous = OpaqueTokens.decodeOrNull(existing, COOKIE_BYTES);
        if (previous != null && MessageDigest.isEqual(Arrays.copyOfRange(previous, RANDOM_BYTES, COOKIE_BYTES),
                signature(Arrays.copyOf(previous, RANDOM_BYTES), identity))) {
            return existing;
        }
        byte[] token = OpaqueTokens.randomBytes(COOKIE_BYTES);
        byte[] signature = signature(Arrays.copyOf(token, RANDOM_BYTES), identity);
        System.arraycopy(signature, 0, token, RANDOM_BYTES, signature.length);
        return OpaqueTokens.encode(token);
    }

    private byte[] signature(byte[] random, GoogleIdentity identity) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            // Domain separation keeps signatures from being accepted as authentication rate-bucket hashes.
            mac.update((byte) 0xff);
            mac.update("yms-google-signup".getBytes(StandardCharsets.US_ASCII));
            mac.update(random);
            mac.update(identity.issuer().getBytes(StandardCharsets.US_ASCII));
            mac.update((byte) 0);
            return mac.doFinal(identity.subject().getBytes(StandardCharsets.US_ASCII));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Cannot initialize HMAC-SHA-256", exception);
        }
    }
}
