package com.yms.auth.service;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.auth.entity.SignupToken;
import com.yms.auth.repository.SignupTokenRepository;
import com.yms.integration.google.GoogleIdentity;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Issues and validates one-use email signup links while only persisting the digest. */
@Service
public class SignupTokenService {

    static final Duration LIFETIME = Duration.ofMinutes(30);
    private static final int TOKEN_BYTES = 32;
    private final SignupTokenRepository tokens;
    private final Clock clock;

    /** Receives the token repository and the application's UTC clock. */
    public SignupTokenService(SignupTokenRepository tokens, Clock clock) {
        this.tokens = tokens;
        this.clock = clock;
    }

    /** Stores an email token and returns the raw value solely for delivery after commit. */
    @Transactional
    public String issueEmail(String normalizedEmail) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        byte[] token = OpaqueTokens.randomBytes(TOKEN_BYTES);
        tokens.save(SignupToken.email(normalizedEmail, OpaqueTokens.hash(token), now, now.plus(LIFETIME)));
        return OpaqueTokens.encode(token);
    }

    /** Stores a token for external Google email verification bound to this browser and revision. */
    @Transactional
    public String issueGoogle(GoogleIdentity identity, String browserCookie, String revision, Instant reservedAt) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        // Queue delays may shorten a verification, but its token must not outlive the browser-bound cookie.
        Instant expiry = reservedAt.truncatedTo(ChronoUnit.SECONDS).plus(LIFETIME);
        if (!expiry.isAfter(now)) {
            throw new ApiException(ApiErrorCode.INVALID_SIGNUP_TOKEN);
        }
        byte[] token = OpaqueTokens.randomBytes(TOKEN_BYTES);
        byte[] browser = OpaqueTokens.decodeOrNull(browserCookie, GoogleSignupCookie.COOKIE_BYTES);
        byte[] authRevision = OpaqueTokens.decodeOrNull(revision, 16);
        if (browser == null || authRevision == null) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        tokens.save(SignupToken.google(identity.email(), OpaqueTokens.hash(token), now, expiry,
                identity.issuer(), identity.subject(), OpaqueTokens.hash(browser), authRevision, identity.name()));
        return OpaqueTokens.encode(token);
    }

    /** Inspects the token for the rate-limited check without consuming it or locking the account. */
    @Transactional(readOnly = true, noRollbackFor = ApiException.class)
    public Verification require(String token, BrowserProof google) {
        return inspect(token, google, false);
    }

    /** Inspects the token under the account-creation transaction before account and session creation. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Verification lock(String token, BrowserProof google) {
        return inspect(token, google, true);
    }

    /** Invalidates all links for the address in the same transaction that creates the account. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void consumeAddress(String normalizedEmail) {
        tokens.removeForEmail(normalizedEmail);
    }

    /** Removes expired links without affecting the validity or lifetime of current links. */
    @Scheduled(initialDelay = 60_000, fixedDelay = 60_000)
    @Transactional
    public void expireTokens() {
        tokens.removeExpired(clock.instant());
    }

    private Verification inspect(String token, BrowserProof proof, boolean lock) {
        byte[] decoded = OpaqueTokens.decodeOrNull(token, TOKEN_BYTES);
        if (decoded == null) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        byte[] hash = OpaqueTokens.hash(decoded);
        Optional<SignupToken> row = lock ? tokens.findLockedByHash(hash) : tokens.findByTokenHash(hash);
        SignupToken link = row.orElseThrow(() -> new ApiException(ApiErrorCode.INVALID_SIGNUP_TOKEN));
        if (!link.expiresAt().isAfter(clock.instant()) || link.google() != (proof != null)) {
            throw new ApiException(ApiErrorCode.INVALID_SIGNUP_TOKEN);
        }
        GoogleIdentity identity = null;
        if (proof != null) {
            byte[] browser = OpaqueTokens.decodeOrNull(proof.cookie(), GoogleSignupCookie.COOKIE_BYTES);
            if (browser == null || !MessageDigest.isEqual(link.googleBrowserHash(), OpaqueTokens.hash(browser))) {
                throw new ApiException(ApiErrorCode.INVALID_SIGNUP_TOKEN);
            }
            byte[] authRevision = OpaqueTokens.decodeOrNull(proof.revision(), 16);
            if (authRevision == null) {
                throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
            }
            if (!MessageDigest.isEqual(link.googleAuthRevision(), authRevision)) {
                throw new ApiException(ApiErrorCode.AUTH_SESSION_CHANGED);
            }
            identity = new GoogleIdentity(link.googleIssuer(), link.googleSubject(), link.email(), link.googleName(), true);
        }
        return new Verification(link.email(), identity);
    }

    /** Supplies the same-browser evidence required by a Google signup link. */
    public record BrowserProof(String cookie, String revision) {
        /** Keeps the cookie and its validation context out of application logs. */
        @Override
        public String toString() {
            return "BrowserProof";
        }
    }

    /** Provides the verified address and optional already-bound Google identity. */
    public record Verification(String normalizedEmail, GoogleIdentity google) {
        /** Keeps personally identifying data out of application logs. */
        @Override
        public String toString() {
            return "Verification[google=" + (google != null) + "]";
        }
    }
}
