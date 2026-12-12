package com.yms.integration.google;

import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;

/** Runs the provider-facing part of Google OpenID Connect. */
public interface GoogleOidcClient {

    /** Builds the browser authorization request and its private server-side exchange state. */
    OAuth2AuthorizationRequest createRequest(String state);

    /** Exchanges and validates the authorization code, discarding all Google tokens on return. */
    GoogleIdentity authenticate(OAuth2AuthorizationRequest request, String code, String state);
}
