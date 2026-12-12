package com.yms._core.security;

import java.io.IOException;
import java.util.Enumeration;
import java.util.List;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.auth.service.SessionService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/** 출처·세션·현재 정책 순서로 REST 인증을 확인한다. */
final class ApiRequestAuthenticationFilter extends OncePerRequestFilter {
    private final RequestMatcher api;
    private final RequestMatcher authPost;
    private final RequestMatcher publicEndpoints;
    private final RequestMatcher consentExceptions;
    private final SessionService sessions;
    private final PolicyConsentService consent;
    private final ApiErrorWriter errors;
    private final String webOrigin;

    ApiRequestAuthenticationFilter(RequestMatcher api, RequestMatcher authPost, RequestMatcher publicEndpoints,
            RequestMatcher consentExceptions, SessionService sessions, PolicyConsentService consent,
            ApiErrorWriter errors, String webOrigin) {
        this.api = api;
        this.authPost = authPost;
        this.publicEndpoints = publicEndpoints;
        this.consentExceptions = consentExceptions;
        this.sessions = sessions;
        this.consent = consent;
        this.errors = errors;
        this.webOrigin = webOrigin;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !api.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (authPost.matches(request)) {
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            if (!webOrigin.equals(singleHeader(request, HttpHeaders.ORIGIN))) {
                errors.write(response, ApiErrorCode.INVALID_AUTH_ORIGIN);
                return;
            }
        }
        if (publicEndpoints.matches(request)) {
            chain.doFilter(request, response);
            return;
        }

        YmsPrincipal principal;
        try {
            principal = sessions.authenticateBearer(singleHeader(request, HttpHeaders.AUTHORIZATION));
            if (!consentExceptions.matches(request)) {
                consent.requireCurrent(principal.userId());
            }
        } catch (ApiException exception) {
            errors.write(response, exception.code());
            return;
        }
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
        SecurityContextHolder.setContext(context);
        chain.doFilter(request, response);
        if (response.getStatus() < 400) {
            sessions.recordActivity(principal);
        }
    }

    private static String singleHeader(HttpServletRequest request, String name) {
        Enumeration<String> values = request.getHeaders(name);
        if (!values.hasMoreElements()) {
            return null;
        }
        String value = values.nextElement();
        return values.hasMoreElements() ? null : value;
    }
}
