package com.yms.integration.google;

import static com.yms.integration.google.GoogleOAuthAttemptService.LoginDisposition.COMPLETE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.auth.service.OpaqueTokens;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;

class GoogleOAuthAttemptServiceTest {

    private static final String REVISION = OpaqueTokens.encode(new byte[16]);
    private static final Instant START = Instant.parse("2026-12-01T00:00:00Z");
    private static final GoogleIdentity IDENTITY = new GoogleIdentity("https://accounts.google.com", "subject",
            "tester@gmail.com", "테스트", true);

    @Test
    void cancellationConsumesStateWithoutContactingTheProvider() {
        GoogleOidcClient provider = mock(GoogleOidcClient.class);
        OAuth2AuthorizationRequest request = request();
        when(provider.createRequest(anyString())).thenReturn(request);
        GoogleOAuthAttemptService attempts = new GoogleOAuthAttemptService(provider, Clock.systemUTC());
        GoogleOAuthAttemptService.StartedAttempt started = attempts.startLogin(REVISION);

        assertThat(attempts.acceptCallback(started.browserCookie(), request.getState(), null, "access_denied",
                identity -> COMPLETE))
                .isEqualTo(new GoogleOAuthAttemptService.Cancelled(false, true));
        assertError(ApiErrorCode.INVALID_GOOGLE_RESULT,
                () -> attempts.acceptCallback(started.browserCookie(), request.getState(), "code", null,
                        identity -> COMPLETE));
        verify(provider).createRequest(anyString());
        verifyNoMoreInteractions(provider);
    }

    @Test
    void completionKeepsTheResultAfterRollbackAndRejectsWrongRevisionAndReuse() {
        GoogleOidcClient provider = mock(GoogleOidcClient.class);
        OAuth2AuthorizationRequest request = request();
        when(provider.createRequest(anyString())).thenReturn(request);
        when(provider.authenticate(request, "code", request.getState())).thenReturn(IDENTITY);
        GoogleOAuthAttemptService attempts = new GoogleOAuthAttemptService(provider, Clock.fixed(START, ZoneOffset.UTC), 1);
        GoogleOAuthAttemptService.StartedAttempt started = attempts.startLogin(REVISION);

        assertError(ApiErrorCode.INVALID_GOOGLE_RESULT,
                () -> attempts.acceptCallback(started.browserCookie(), "different", "code", null,
                        identity -> COMPLETE));
        assertThat(attempts.acceptCallback(started.browserCookie(), request.getState(), "code", null,
                identity -> COMPLETE))
                .isEqualTo(new GoogleOAuthAttemptService.LoginReady());
        assertError(ApiErrorCode.AUTH_SESSION_CHANGED, () -> attempts.completeLogin(started.browserCookie(),
                started.attemptId(), OpaqueTokens.encode(new byte[] {1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0}),
                GoogleIdentity::subject));
        assertError(ApiErrorCode.AUTH_RATE_LIMITED, () -> attempts.completeLogin(started.browserCookie(),
                started.attemptId(), REVISION, identity -> { throw new ApiException(ApiErrorCode.AUTH_RATE_LIMITED); }));
        assertError(ApiErrorCode.INVALID_GOOGLE_RESULT,
                () -> attempts.acceptCallback(started.browserCookie(), request.getState(), null, "access_denied",
                        identity -> COMPLETE));
        assertError(ApiErrorCode.AUTH_RATE_LIMITED, () -> attempts.startLogin(REVISION));
        String subject = attempts.completeLogin(started.browserCookie(), started.attemptId(), REVISION,
                GoogleIdentity::subject);
        assertThat(subject).isEqualTo("subject");
        assertError(ApiErrorCode.INVALID_GOOGLE_RESULT,
                () -> attempts.completeLogin(started.browserCookie(), started.attemptId(), REVISION, GoogleIdentity::subject));
        assertThat(attempts.startLogin(REVISION).attemptId()).isNotEqualTo(started.attemptId());
    }

    @Test
    void loginAndLinkShareCapacityEvenWhenStartedConcurrently() throws Exception {
        GoogleOidcClient provider = mock(GoogleOidcClient.class);
        when(provider.createRequest(anyString())).thenReturn(request());
        GoogleOAuthAttemptService attempts = new GoogleOAuthAttemptService(provider, Clock.fixed(START, ZoneOffset.UTC), 1);
        CyclicBarrier ready = new CyclicBarrier(2);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<GoogleOAuthAttemptService.StartedAttempt> login = executor.submit(() -> {
                ready.await(5, TimeUnit.SECONDS);
                return attempts.startLogin(REVISION);
            });
            Future<GoogleOAuthAttemptService.StartedAttempt> link = executor.submit(() -> {
                ready.await(5, TimeUnit.SECONDS);
                return attempts.startLink(3L, "link-context");
            });
            int admitted = 0;
            for (Future<GoogleOAuthAttemptService.StartedAttempt> pending : List.of(login, link)) {
                try {
                    assertThat(pending.get(5, TimeUnit.SECONDS).browserCookie()).isNotBlank();
                    admitted++;
                } catch (ExecutionException failure) {
                    assertThat(failure.getCause()).isInstanceOfSatisfying(ApiException.class, error -> {
                        assertThat(error.code()).isEqualTo(ApiErrorCode.AUTH_RATE_LIMITED);
                        assertThat(error.retryAfterSeconds()).isEqualTo(600);
                    });
                }
            }
            assertThat(admitted).isEqualTo(1);
        }

        verify(provider).createRequest(anyString());
    }

    @Test
    void capacityReportsEarliestExpiryAndReclaimsItBeforeScheduledCleanup() {
        GoogleOidcClient provider = mock(GoogleOidcClient.class);
        OAuth2AuthorizationRequest request = request();
        when(provider.createRequest(anyString())).thenReturn(request);
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenReturn(START);
        GoogleOAuthAttemptService attempts = new GoogleOAuthAttemptService(provider, clock, 2);
        GoogleOAuthAttemptService.StartedAttempt oldest = attempts.startLogin(REVISION);
        when(clock.instant()).thenReturn(START.plusSeconds(10));
        GoogleOAuthAttemptService.StartedAttempt newer = attempts.startLink(3L, "link-context");
        when(clock.instant()).thenReturn(oldest.expiresAt().minusMillis(1_200));

        assertThatThrownBy(() -> attempts.startLogin(REVISION)).isInstanceOfSatisfying(ApiException.class, error -> {
            assertThat(error.code()).isEqualTo(ApiErrorCode.AUTH_RATE_LIMITED);
            assertThat(error.retryAfterSeconds()).isEqualTo(2);
        });

        when(clock.instant()).thenReturn(oldest.expiresAt());
        assertThat(attempts.startLogin(REVISION).expiresAt()).isAfter(newer.expiresAt());
        assertError(ApiErrorCode.INVALID_GOOGLE_RESULT,
                () -> attempts.acceptCallback(oldest.browserCookie(), request.getState(), null, "access_denied",
                        identity -> COMPLETE));
        assertError(ApiErrorCode.AUTH_RATE_LIMITED, () -> attempts.startLogin(REVISION));
    }

    @Test
    void providerSetupAndTerminalCallbackFailuresLeaveCapacityAvailable() {
        GoogleOidcClient provider = mock(GoogleOidcClient.class);
        OAuth2AuthorizationRequest request = request();
        when(provider.createRequest(anyString())).thenThrow(new ApiException(ApiErrorCode.SERVICE_UNAVAILABLE))
                .thenReturn(request);
        when(provider.authenticate(request, "code", request.getState()))
                .thenThrow(new ApiException(ApiErrorCode.INVALID_GOOGLE_RESULT));
        GoogleOAuthAttemptService attempts = new GoogleOAuthAttemptService(provider, Clock.fixed(START, ZoneOffset.UTC), 1);
        assertError(ApiErrorCode.SERVICE_UNAVAILABLE, () -> attempts.startLogin(REVISION));
        GoogleOAuthAttemptService.StartedAttempt started = attempts.startLogin(REVISION);

        assertThat(attempts.acceptCallback(started.browserCookie(), request.getState(), "code", null,
                identity -> COMPLETE)).isEqualTo(new GoogleOAuthAttemptService.Cancelled(false, false));
        assertThat(attempts.startLink(3L, "link-context").attemptId()).isNotEqualTo(started.attemptId());
    }

    @Test
    void verifiedExternalAddressStillRequiresApplicationEmailConfirmation() {
        GoogleIdentity identity = GoogleIdentity.fromVerifiedClaims(Map.of("iss", "https://accounts.google.com",
                "sub", "CaseSensitive", "email", "External@example.com", "email_verified", true, "name", "A"));

        assertThat(identity.subject()).isEqualTo("CaseSensitive");
        assertThat(identity.email()).isEqualTo("external@example.com");
        assertThat(identity.ownsEmail()).isFalse();
        assertThat(identity.name()).isEqualTo("사용자");
    }

    private static void assertError(ApiErrorCode expected, org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(ApiException.class,
                failure -> assertThat(failure.code()).isEqualTo(expected));
    }

    private static OAuth2AuthorizationRequest request() {
        return OAuth2AuthorizationRequest.authorizationCode().authorizationUri("https://provider.example/authorize")
                .clientId("test-client").redirectUri("https://app.example/api/auth/google/callback")
                .state("test-state").scope("openid").build();
    }
}
