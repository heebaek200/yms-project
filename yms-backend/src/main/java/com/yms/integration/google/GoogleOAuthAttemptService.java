package com.yms.integration.google;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.auth.service.OpaqueTokens;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Binds the provider callback and the separate browser completion to one short-lived OAuth attempt. */
@Service
public class GoogleOAuthAttemptService {

    private static final Duration LIFETIME = Duration.ofMinutes(10);
    private static final int MAX_ACTIVE_ATTEMPTS = 1_024;

    // The deployment runs one backend instance. Restarting it expires in-flight OAuth attempts.
    private final Map<String, Attempt> attempts = new HashMap<>();
    private final GoogleOidcClient oidc;
    private final Clock clock;
    private final int maxActiveAttempts;

    /** Creates the browser-bound attempt store and receives the provider adapter. */
    @Autowired
    public GoogleOAuthAttemptService(GoogleOidcClient oidc, Clock clock) {
        this(oidc, clock, MAX_ACTIVE_ATTEMPTS);
    }

    GoogleOAuthAttemptService(GoogleOidcClient oidc, Clock clock, int maxActiveAttempts) {
        if (maxActiveAttempts < 1) {
            throw new IllegalArgumentException("OAuth attempt capacity must be positive");
        }
        this.oidc = oidc;
        this.clock = clock;
        this.maxActiveAttempts = maxActiveAttempts;
    }

    /** Prepares an anonymous login attempt for the authentication revision observed by the browser. */
    public StartedAttempt startLogin(String revision) {
        requireRevision(revision);
        return start(revision, null, null);
    }

    /** Prepares a link attempt bound to the caller's already validated email login session. */
    public StartedAttempt startLink(long userId, String sessionContext) {
        return start(null, userId, Objects.requireNonNull(sessionContext));
    }

    /**
     * Consumes one callback state and stages the login identity only when the account can proceed.
     *
     * @param browserCookie private OAuth attempt cookie
     * @param state provider redirect state
     * @param code authorization code on success
     * @param error provider error on failure
     * @param classifyLogin account disposition for a verified anonymous login result
     * @return the link, login or failure outcome for a browser redirect
     */
    public CallbackResult acceptCallback(String browserCookie, String state, String code, String error,
            Function<GoogleIdentity, LoginDisposition> classifyLogin) {
        Attempt attempt = find(browserCookie);
        if (state == null || state.isBlank() || (code == null) == (error == null)
                || (code != null && code.isBlank()) || (error != null && error.isBlank())) {
            throw new ApiException(ApiErrorCode.INVALID_GOOGLE_RESULT);
        }
        synchronized (attempt) {
            requireLive(attempt);
            if (!attempt.request.getState().equals(state) || attempt.callbackUsed) {
                throw new ApiException(ApiErrorCode.INVALID_GOOGLE_RESULT);
            }
            attempt.callbackUsed = true;
        }

        boolean keepForCompletion = false;
        try {
            CallbackResult result = resolveCallback(attempt, state, code, error, classifyLogin);
            keepForCompletion = result instanceof LoginReady;
            return result;
        } finally {
            if (!keepForCompletion) {
                remove(attempt);
            }
        }
    }

    private CallbackResult resolveCallback(Attempt attempt, String state, String code, String error,
            Function<GoogleIdentity, LoginDisposition> classifyLogin) {
        if (error != null) {
            return new Cancelled(attempt.linkedUserId != null, "access_denied".equals(error));
        }
        GoogleIdentity identity;
        try {
            identity = oidc.authenticate(attempt.request, code, state);
        } catch (ApiException failure) {
            return new Cancelled(attempt.linkedUserId != null, false);
        }
        synchronized (attempt) {
            if (!attempt.expiresAt.isAfter(clock.instant())) {
                return new Cancelled(attempt.linkedUserId != null, false);
            }
            if (attempt.linkedUserId != null) {
                return new LinkReady(attempt.linkedUserId, attempt.linkSessionContext, identity);
            }
            return switch (classifyLogin.apply(identity)) {
                case COMPLETE -> {
                    attempt.identity = identity;
                    yield new LoginReady();
                }
                case LINK_REQUIRED -> new LinkRequired();
                case INVALID -> new Cancelled(false, false);
            };
        }
    }

    /**
     * Completes a verified login result exactly once. The supplied operation must return only after its
     * own write transaction commits. Exceptions leave the current result usable until it expires.
     */
    @Transactional(propagation = Propagation.NEVER)
    public <T> T completeLogin(String browserCookie, String attemptId, String revision,
                               Function<GoogleIdentity, T> operation) {
        requireRevision(revision);
        if (OpaqueTokens.decodeOrNull(attemptId, 16) == null) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        Attempt attempt = find(browserCookie);
        synchronized (attempt) {
            requireLive(attempt);
            if (!attempt.id.equals(attemptId) || attempt.identity == null) {
                throw new ApiException(ApiErrorCode.INVALID_GOOGLE_RESULT);
            }
            if (!attempt.revision.equals(revision)) {
                throw new ApiException(ApiErrorCode.AUTH_SESSION_CHANGED);
            }
            T result = operation.apply(attempt.identity);
            attempt.identity = null;
            remove(attempt);
            return result;
        }
    }

    /** Removes expired OAuth attempts and their identity results. */
    @Scheduled(initialDelay = 60_000, fixedDelay = 60_000)
    public void expireAttempts() {
        synchronized (attempts) {
            removeExpired(clock.instant());
        }
    }

    private StartedAttempt start(String revision, Long linkedUserId, String linkSessionContext) {
        // Admission and insertion share a lock so concurrent starts cannot exceed the store cap.
        synchronized (attempts) {
            Instant now = clock.instant();
            if (attempts.size() == maxActiveAttempts) {
                removeExpired(now);
                if (attempts.size() == maxActiveAttempts) {
                    Instant earliestExpiration = attempts.values().stream().map(attempt -> attempt.expiresAt)
                            .min(Comparator.naturalOrder()).orElseThrow();
                    throw new ApiException(ApiErrorCode.AUTH_RATE_LIMITED, Duration.between(now, earliestExpiration));
                }
            }
            String id = OpaqueTokens.encode(OpaqueTokens.randomBytes(16));
            byte[] browserCookie = OpaqueTokens.randomBytes(32);
            String key = OpaqueTokens.encode(OpaqueTokens.hash(browserCookie));
            OAuth2AuthorizationRequest request = oidc.createRequest(OpaqueTokens.encode(OpaqueTokens.randomBytes(32)));
            Instant expiration = now.plus(LIFETIME);
            attempts.put(key, new Attempt(key, id, request, expiration, revision, linkedUserId, linkSessionContext));
            return new StartedAttempt(id, OpaqueTokens.encode(browserCookie), request.getAuthorizationRequestUri(),
                    expiration);
        }
    }

    private void removeExpired(Instant now) {
        attempts.values().removeIf(attempt -> !attempt.expiresAt.isAfter(now));
    }

    private void remove(Attempt attempt) {
        synchronized (attempts) {
            attempts.remove(attempt.key, attempt);
        }
    }

    private Attempt find(String browserCookie) {
        byte[] decoded = OpaqueTokens.decodeOrNull(browserCookie, 32);
        if (decoded == null) {
            throw new ApiException(ApiErrorCode.INVALID_GOOGLE_RESULT);
        }
        String key = OpaqueTokens.encode(OpaqueTokens.hash(decoded));
        Attempt attempt;
        synchronized (attempts) {
            attempt = attempts.get(key);
        }
        if (attempt == null) {
            throw new ApiException(ApiErrorCode.INVALID_GOOGLE_RESULT);
        }
        return attempt;
    }

    private void requireLive(Attempt attempt) {
        if (!attempt.expiresAt.isAfter(clock.instant())) {
            throw new ApiException(ApiErrorCode.INVALID_GOOGLE_RESULT);
        }
    }

    private static void requireRevision(String revision) {
        if (OpaqueTokens.decodeOrNull(revision, 16) == null) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
    }

    /** Gives the browser an authorization URL, a non-cookie completion ID and its private cookie value. */
    public record StartedAttempt(String attemptId, String browserCookie, String authorizationUrl, Instant expiresAt) {
        /** Omits authorization and cookie material from diagnostic output. */
        @Override
        public String toString() {
            return "StartedAttempt[expiresAt=" + expiresAt + "]";
        }
    }

    /** Outcome of the provider redirect without issuing an application session cookie. */
    public sealed interface CallbackResult permits LoginReady, LinkRequired, LinkReady, Cancelled {
    }

    /** Determines whether a verified anonymous callback can proceed to completion. */
    public enum LoginDisposition {
        COMPLETE,
        LINK_REQUIRED,
        INVALID
    }

    /** Indicates the browser can request completion in the current tab. */
    public record LoginReady() implements CallbackResult {
    }

    /** Directs a user who owns an existing account to authenticate and link it instead. */
    public record LinkRequired() implements CallbackResult {
    }

    /** Carries the original linking context to be revalidated in the domain write transaction. */
    public record LinkReady(long userId, String sessionContext, GoogleIdentity identity) implements CallbackResult {
        /** Omits credentials and identity details from diagnostic output. */
        @Override
        public String toString() {
            return "LinkReady";
        }
    }

    /** Distinguishes an explicit user cancellation from another provider failure. */
    public record Cancelled(boolean link, boolean byUser) implements CallbackResult {
    }

    private static final class Attempt {
        private final String key;
        private final String id;
        private final OAuth2AuthorizationRequest request;
        private final Instant expiresAt;
        private final String revision;
        private final Long linkedUserId;
        private final String linkSessionContext;
        private boolean callbackUsed;
        private GoogleIdentity identity;

        private Attempt(String key, String id, OAuth2AuthorizationRequest request, Instant expiresAt, String revision,
                        Long linkedUserId, String linkSessionContext) {
            this.key = key;
            this.id = id;
            this.request = request;
            this.expiresAt = expiresAt;
            this.revision = revision;
            this.linkedUserId = linkedUserId;
            this.linkSessionContext = linkSessionContext;
        }
    }
}
