package com.yms.integration.google;

import static com.yms.integration.google.GoogleOAuthAttemptService.LoginDisposition.COMPLETE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.auth.service.OpaqueTokens;
import java.time.Clock;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;

class GoogleOAuthAttemptServiceTest {

    private static final String REVISION = OpaqueTokens.encode(new byte[16]);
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
        org.mockito.Mockito.verify(provider).createRequest(anyString());
        verifyNoMoreInteractions(provider);
    }

    @Test
    void completionKeepsTheResultAfterRollbackAndRejectsWrongRevisionAndReuse() {
        GoogleOidcClient provider = mock(GoogleOidcClient.class);
        OAuth2AuthorizationRequest request = request();
        when(provider.createRequest(anyString())).thenReturn(request);
        when(provider.authenticate(request, "code", request.getState())).thenReturn(IDENTITY);
        GoogleOAuthAttemptService attempts = new GoogleOAuthAttemptService(provider, Clock.systemUTC());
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
        String subject = attempts.completeLogin(started.browserCookie(), started.attemptId(), REVISION,
                GoogleIdentity::subject);
        assertThat(subject).isEqualTo("subject");
        assertError(ApiErrorCode.INVALID_GOOGLE_RESULT,
                () -> attempts.completeLogin(started.browserCookie(), started.attemptId(), REVISION, GoogleIdentity::subject));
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
