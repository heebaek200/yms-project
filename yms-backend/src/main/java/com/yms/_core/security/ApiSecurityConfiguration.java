package com.yms._core.security;

import java.util.ArrayList;
import java.util.List;

import com.yms._core.error.ApiErrorCode;
import com.yms.auth.service.SessionService;
import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/** 공개 인증 경로와 Bearer 보호 경로를 고정하고 세션 생성 및 form 로그인 설정을 비활성화한다. */
@Configuration(proxyBeanMethods = false)
public class ApiSecurityConfiguration {
    private static final RequestMatcher API = new OrRequestMatcher(path("/api"), path("/api/**"));
    private static final RequestMatcher AUTH_POST = new OrRequestMatcher(
            PathPatternRequestMatcher.pathPattern(HttpMethod.POST, "/api/auth"),
            PathPatternRequestMatcher.pathPattern(HttpMethod.POST, "/api/auth/**"));

    /** 인증과 정책 동의를 검사한 뒤 MVC로 요청을 전달하는 필터 체인을 구성한다. */
    @Bean
    public SecurityFilterChain apiSecurityFilterChain(HttpSecurity http, SessionService sessions,
            PolicyConsentService consent, ApiErrorWriter errors, @Value("${yms.web-origin}") String webOrigin)
            throws Exception {
        RequestMatcher publicAuth = authPaths(HttpMethod.GET, "/policy", "/google/callback");
        RequestMatcher publicAuthPosts = authPaths(HttpMethod.POST, "/signup", "/signup/confirm", "/login",
                "/session", "/logout", "/session-issuance", "/session-issuance/resolve", "/google/start",
                "/google/complete", "/google/confirm-email");
        RequestMatcher publicEndpoints = new OrRequestMatcher(publicAuth, publicAuthPosts);
        RequestMatcher consentExceptions = authPaths(HttpMethod.POST, "/policy/accept", "/google/link");
        ApiRequestAuthenticationFilter authentication = new ApiRequestAuthenticationFilter(API, AUTH_POST,
                publicEndpoints, consentExceptions, sessions, consent, errors, webOrigin);
        return http.csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(configurer -> configurer.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(registry -> registry.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(publicEndpoints).permitAll()
                        .requestMatchers(API).authenticated()
                        .anyRequest().permitAll())
                .exceptionHandling(configurer -> configurer
                        .authenticationEntryPoint((request, response, failure) ->
                                errors.write(response, ApiErrorCode.UNAUTHORIZED_SESSION))
                        .accessDeniedHandler((request, response, failure) ->
                                errors.write(response, ApiErrorCode.FORBIDDEN_WORKSPACE_ACCESS)))
                .addFilterBefore(authentication, UsernamePasswordAuthenticationFilter.class)
                .build();
    }

    /** Security 방화벽이 거부한 잘못된 경로를 공통 오류로 작성한다. */
    @Bean
    public WebSecurityCustomizer rejectedRequests(ApiErrorWriter errors) {
        return web -> web.requestRejectedHandler((request, response, failure) ->
                errors.write(response, ApiErrorCode.INVALID_INPUT_VALUE));
    }

    /** 로컬 계정 암호 확인에 사용하는 BCrypt 인코더를 제공한다. */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    private static RequestMatcher authPaths(HttpMethod method, String... endpoints) {
        List<RequestMatcher> matchers = new ArrayList<>();
        for (String endpoint : endpoints) {
            matchers.add(PathPatternRequestMatcher.pathPattern(method, "/api/auth" + endpoint));
        }
        return new OrRequestMatcher(matchers);
    }

    private static RequestMatcher path(String path) {
        return PathPatternRequestMatcher.pathPattern(path);
    }
}
