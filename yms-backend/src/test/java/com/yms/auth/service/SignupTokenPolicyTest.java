package com.yms.auth.service;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.auth.entity.SignupToken;
import com.yms.auth.repository.SignupTokenRepository;
import com.yms.auth.service.SignupTokenService.BrowserProof;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SignupTokenPolicyTest {
    private static final Instant NOW = Instant.parse("2026-12-12T07:00:00Z");
    private static final String EMAIL = "verified@example.test";
    private static final byte[] RAW_TOKEN = new byte[32];
    private static final String TOKEN = OpaqueTokens.encode(RAW_TOKEN);
    private static final byte[] BROWSER = bytes(GoogleSignupCookie.COOKIE_BYTES, 1);
    private static final byte[] REVISION = bytes(16, 1);

    private final SignupTokenRepository repository = mock(SignupTokenRepository.class);
    private final SignupTokenService service = new SignupTokenService(repository, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void rejectsACanonicalLengthWithNoncanonicalPaddingBitsBeforeLookingUpTheToken() {
        String alternateEncoding = TOKEN.substring(0, TOKEN.length() - 1) + "B";

        expectError(alternateEncoding, null, ApiErrorCode.INVALID_INPUT_VALUE);

        verifyNoInteractions(repository);
    }

    @Test
    void rejectsTheExactExpiryInstantDuringPreviewAndLockedConfirmation() {
        byte[] hash = OpaqueTokens.hash(RAW_TOKEN);
        SignupToken expired = SignupToken.email(EMAIL, hash, NOW.minusSeconds(1800), NOW);
        when(repository.findByTokenHash(hash)).thenReturn(Optional.of(expired));
        when(repository.findLockedByHash(hash)).thenReturn(Optional.of(expired));

        expectError(TOKEN, null, ApiErrorCode.INVALID_SIGNUP_TOKEN);
        assertThatExceptionOfType(ApiException.class).isThrownBy(() -> service.lock(TOKEN, null))
                .satisfies(error -> assertThat(error.code()).isEqualTo(ApiErrorCode.INVALID_SIGNUP_TOKEN));

        verify(repository).findLockedByHash(hash);
    }

    @Test
    void doesNotAllowGoogleLinksInTheOrdinaryEmailConfirmationPath() {
        stubGoogleToken();

        expectError(TOKEN, null, ApiErrorCode.INVALID_SIGNUP_TOKEN);
    }

    @Test
    void distinguishesStaleBrowserRevisionFromAConfirmationLinkOpenedInTheWrongBrowser() {
        stubGoogleToken();
        BrowserProof changedRevision = proof(BROWSER, bytes(16, 2));
        BrowserProof differentBrowser = proof(bytes(GoogleSignupCookie.COOKIE_BYTES, 2), REVISION);

        expectError(TOKEN, differentBrowser, ApiErrorCode.INVALID_SIGNUP_TOKEN);
        expectError(TOKEN, changedRevision, ApiErrorCode.AUTH_SESSION_CHANGED);

        SignupTokenService.Verification verified = service.require(TOKEN, proof(BROWSER, REVISION));
        assertThat(verified.normalizedEmail()).isEqualTo(EMAIL);
        assertThat(verified.google().subject()).isEqualTo("original-subject");
    }

    private void stubGoogleToken() {
        byte[] hash = OpaqueTokens.hash(RAW_TOKEN);
        SignupToken google = SignupToken.google(EMAIL, hash, NOW.minusSeconds(15), NOW.plusSeconds(30),
                "https://accounts.google.com", "original-subject", OpaqueTokens.hash(BROWSER), REVISION, "Verified");
        when(repository.findByTokenHash(hash)).thenReturn(Optional.of(google));
    }

    private void expectError(String token, BrowserProof proof, ApiErrorCode code) {
        assertThatExceptionOfType(ApiException.class).isThrownBy(() -> service.require(token, proof))
                .satisfies(error -> assertThat(error.code()).isEqualTo(code));
    }

    private static BrowserProof proof(byte[] cookie, byte[] revision) {
        return new BrowserProof(OpaqueTokens.encode(cookie), OpaqueTokens.encode(revision));
    }

    private static byte[] bytes(int length, int firstByte) {
        byte[] bytes = new byte[length];
        bytes[0] = (byte) firstByte;
        return bytes;
    }
}
