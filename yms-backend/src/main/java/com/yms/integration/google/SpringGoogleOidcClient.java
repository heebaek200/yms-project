package com.yms.integration.google;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.auth.service.OpaqueTokens;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.client.endpoint.RestClientAuthorizationCodeTokenResponseClient;
import org.springframework.security.oauth2.client.oidc.authentication.OidcAuthorizationCodeAuthenticationProvider;
import org.springframework.security.oauth2.client.oidc.authentication.OidcIdTokenDecoderFactory;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.client.authentication.OAuth2LoginAuthenticationToken;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationExchange;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationResponse;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.core.oidc.endpoint.OidcParameterNames;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.jwt.MappedJwtClaimSetConverter;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Uses Spring Security's OIDC code provider without retaining Google credentials or a servlet login session. */
@Component
@Profile("!test")
public class SpringGoogleOidcClient implements GoogleOidcClient {

    static final String ISSUER = "https://accounts.google.com";
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final ClientRegistration client;
    private final OidcAuthorizationCodeAuthenticationProvider provider;

    /** Creates the configured Google client without making provider calls on application startup. */
    @Autowired
    public SpringGoogleOidcClient(@Value("${GOOGLE_OAUTH_CLIENT_ID:}") String clientId,
                                  @Value("${GOOGLE_OAUTH_CLIENT_SECRET:}") String clientSecret,
                                  @Value("${YMS_WEB_ORIGIN:http://localhost:5173}") String origin) {
        this(clientId.isBlank() || clientSecret.isBlank() ? null : CommonOAuth2Provider.GOOGLE.getBuilder("google")
                .clientId(clientId).clientSecret(clientSecret).issuerUri(ISSUER)
                .scope("openid", "email", "profile").redirectUri(origin + "/api/auth/google/callback").build());
    }

    SpringGoogleOidcClient(ClientRegistration client) {
        this.client = client;
        RestClientAuthorizationCodeTokenResponseClient tokenClient = new RestClientAuthorizationCodeTokenResponseClient();
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(TIMEOUT);
        factory.setReadTimeout(TIMEOUT);
        OAuth2ErrorResponseErrorHandler errorHandler = new OAuth2ErrorResponseErrorHandler();
        tokenClient.setRestClient(RestClient.builder().requestFactory(factory)
                .configureMessageConverters(converters -> converters.disableDefaults()
                        .addCustomConverter(new FormHttpMessageConverter())
                        .addCustomConverter(new OAuth2AccessTokenResponseHttpMessageConverter()))
                .defaultStatusHandler(HttpStatusCode::isError, (request, response) ->
                        errorHandler.handleError(request.getURI(), request.getMethod(), response)).build());
        provider = new OidcAuthorizationCodeAuthenticationProvider(tokenClient,
                request -> new DefaultOidcUser(List.of(), request.getIdToken()));
        OidcIdTokenDecoderFactory idTokens = new OidcIdTokenDecoderFactory();
        idTokens.setClaimTypeConverterFactory(registration -> MappedJwtClaimSetConverter.withDefaults(Map.of(
                "iss", issuer -> "accounts.google.com".equals(issuer) ? ISSUER : issuer)));
        provider.setJwtDecoderFactory(idTokens);
    }

    /** Creates an authorization request with state, hashed nonce and PKCE. */
    @Override
    public OAuth2AuthorizationRequest createRequest(String state) {
        ClientRegistration registration = requireConfiguration();
        String nonce = OpaqueTokens.encode(OpaqueTokens.randomBytes(32));
        OAuth2AuthorizationRequest.Builder request = OAuth2AuthorizationRequest.authorizationCode()
                .authorizationUri(registration.getProviderDetails().getAuthorizationUri()).clientId(registration.getClientId())
                .redirectUri(registration.getRedirectUri()).scopes(registration.getScopes()).state(state)
                .attributes(attributes -> attributes.put(OidcParameterNames.NONCE, nonce))
                .additionalParameters(parameters -> parameters.put(OidcParameterNames.NONCE,
                        OpaqueTokens.encode(OpaqueTokens.hash(nonce.getBytes(StandardCharsets.US_ASCII)))));
        OAuth2AuthorizationRequestCustomizers.withPkce().accept(request);
        return request.build();
    }

    /** Checks signature, audience, validity and nonce and returns only approved identity claims. */
    @Override
    public GoogleIdentity authenticate(OAuth2AuthorizationRequest request, String code, String state) {
        ClientRegistration registration = requireConfiguration();
        OAuth2AuthorizationResponse response = OAuth2AuthorizationResponse.success(code)
                .redirectUri(registration.getRedirectUri()).state(state).build();
        try {
            OAuth2LoginAuthenticationToken authentication = (OAuth2LoginAuthenticationToken) provider.authenticate(
                    new OAuth2LoginAuthenticationToken(registration, new OAuth2AuthorizationExchange(request, response)));
            if (authentication != null && authentication.getPrincipal() instanceof OidcUser principal) {
                return GoogleIdentity.fromVerifiedClaims(principal.getClaims());
            }
        } catch (AuthenticationServiceException exception) {
            throw new ApiException(ApiErrorCode.SERVICE_UNAVAILABLE);
        } catch (AuthenticationException exception) {
            throw new ApiException(ApiErrorCode.INVALID_GOOGLE_RESULT);
        }
        throw new ApiException(ApiErrorCode.INVALID_GOOGLE_RESULT);
    }

    private ClientRegistration requireConfiguration() {
        if (client == null) {
            throw new ApiException(ApiErrorCode.SERVICE_UNAVAILABLE);
        }
        return client;
    }

}
