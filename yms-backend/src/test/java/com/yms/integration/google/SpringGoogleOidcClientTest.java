package com.yms.integration.google;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.Date;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;

class SpringGoogleOidcClientTest {

    private static final String CLIENT_ID = "yms-oidc-test";
    private static final String REDIRECT = "https://yms.example/api/auth/google/callback";
    private static final String KEY_ID = "local-test-key";
    private static final Map<String, String> TOKENS = new ConcurrentHashMap<>();
    private static final Map<String, Map<String, String>> TOKEN_FORMS = new ConcurrentHashMap<>();
    private static final AtomicInteger KEY_REQUESTS = new AtomicInteger();
    private static HttpServer provider;
    private static RSAKey trustedKey;
    private static RSAKey otherKey;
    private static SpringGoogleOidcClient client;

    @BeforeAll
    static void startProvider() throws Exception {
        trustedKey = new RSAKeyGenerator(2048).keyID(KEY_ID).generate();
        otherKey = new RSAKeyGenerator(2048).keyID(KEY_ID).generate();
        provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        provider.createContext("/token", SpringGoogleOidcClientTest::exchangeCode);
        provider.createContext("/jwks", exchange -> {
            KEY_REQUESTS.incrementAndGet();
            respond(exchange, 200, new JWKSet(trustedKey.toPublicJWK()).toString());
        });
        provider.start();
        String local = "http://127.0.0.1:" + provider.getAddress().getPort();
        ClientRegistration registration = CommonOAuth2Provider.GOOGLE.getBuilder("google")
                .clientId(CLIENT_ID).clientSecret("test-client-secret").issuerUri(SpringGoogleOidcClient.ISSUER)
                .scope("openid", "email", "profile").redirectUri(REDIRECT).tokenUri(local + "/token")
                .jwkSetUri(local + "/jwks").build();
        client = new SpringGoogleOidcClient(registration);
    }

    @AfterAll
    static void stopProvider() {
        if (provider != null) {
            provider.stop(0);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://accounts.google.com", "accounts.google.com"})
    void verifiesGoogleCodeAndBothAcceptedIssuerForms(String issuer) throws Exception {
        OAuth2AuthorizationRequest request = client.createRequest("valid-state");
        String code = "valid-" + issuer;
        String nonce = request.getAdditionalParameters().get("nonce").toString();
        TOKENS.put(code, signedToken(trustedKey, issuer, CLIENT_ID, futureExpiry(), nonce));

        GoogleIdentity identity = client.authenticate(request, code, request.getState());

        assertThat(identity).isEqualTo(new GoogleIdentity(SpringGoogleOidcClient.ISSUER, "Provider-Subject",
                "creator@gmail.com", "크리에이터", true));
        assertThat(request.getScopes()).containsExactlyInAnyOrder("openid", "email", "profile");
        assertThat(request.getAttributes()).containsKey("nonce");
        assertThat(request.getAdditionalParameters()).containsEntry("code_challenge_method", "S256");
        assertThat(TOKEN_FORMS.get(code)).containsEntry("grant_type", "authorization_code")
                .containsEntry("redirect_uri", REDIRECT)
                .containsEntry("code_verifier", request.getAttributes().get("code_verifier").toString());
        assertThat(KEY_REQUESTS.get()).isPositive();
    }

    @ParameterizedTest
    @EnumSource(Rejection.class)
    void rejectsAnInvalidProviderToken(Rejection rejection) throws Exception {
        OAuth2AuthorizationRequest request = client.createRequest("state-" + rejection.name());
        String nonce = request.getAdditionalParameters().get("nonce").toString();
        RSAKey signer = rejection == Rejection.SIGNATURE ? otherKey : trustedKey;
        String issuer = rejection == Rejection.ISSUER ? "https://issuer.example" : SpringGoogleOidcClient.ISSUER;
        String audience = rejection == Rejection.AUDIENCE ? "wrong-client" : CLIENT_ID;
        Instant expiry = rejection == Rejection.EXPIRED ? Instant.now().minusSeconds(300) : futureExpiry();
        String tokenNonce = rejection == Rejection.NONCE ? "wrong-nonce" : nonce;
        String code = "rejected-" + rejection.name();
        TOKENS.put(code, signedToken(signer, issuer, audience, expiry, tokenNonce));

        assertThatThrownBy(() -> client.authenticate(request, code, request.getState()))
                .isInstanceOfSatisfying(ApiException.class,
                        error -> assertThat(error.code()).isEqualTo(ApiErrorCode.INVALID_GOOGLE_RESULT));
        assertThat(TOKEN_FORMS).containsKey(code);
    }

    private static Instant futureExpiry() {
        return Instant.now().plusSeconds(900);
    }

    private static String signedToken(RSAKey key, String issuer, String audience, Instant expiry, String nonce)
            throws Exception {
        Instant now = Instant.now();
        Instant issuedAt = expiry.isBefore(now) ? expiry.minusSeconds(900) : now.minusSeconds(30);
        JWTClaimsSet claims = new JWTClaimsSet.Builder().subject("Provider-Subject").issuer(issuer).audience(audience)
                .issueTime(Date.from(issuedAt)).expirationTime(Date.from(expiry)).claim("nonce", nonce)
                .claim("name", "크리에이터").claim("email", "Creator@gmail.com").claim("email_verified", true).build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY_ID).build(), claims);
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    private static void exchangeCode(HttpExchange exchange) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            respond(exchange, 405, "{\"error\":\"invalid_request\"}");
            return;
        }
        String encoded = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Map<String, String> form = Arrays.stream(encoded.split("&")).map(parameter -> parameter.split("=", 2))
                .filter(parameter -> parameter.length == 2)
                .collect(Collectors.toMap(parameter -> URLDecoder.decode(parameter[0], StandardCharsets.UTF_8),
                        parameter -> URLDecoder.decode(parameter[1], StandardCharsets.UTF_8)));
        String code = form.get("code");
        String jwt = code == null ? null : TOKENS.remove(code);
        if (jwt == null) {
            respond(exchange, 400, "{\"error\":\"invalid_grant\"}");
            return;
        }
        TOKEN_FORMS.put(code, form);
        respond(exchange, 200, """
                {"access_token":"test-provider-token","token_type":"Bearer","expires_in":900,"id_token":"%s"}
                """.formatted(jwt));
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        try (exchange) {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }

    enum Rejection {
        SIGNATURE, ISSUER, AUDIENCE, EXPIRED, NONCE
    }
}
