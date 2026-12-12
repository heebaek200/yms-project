package com.yms.auth.controller;

import java.time.Instant;

import com.yms._core.response.ApiResponse;
import com.yms._core.security.PolicyConsentService;
import com.yms._core.security.YmsPrincipal;
import com.yms.auth.dto.PolicyAcceptanceRequest;
import com.yms.auth.dto.PolicyAcceptanceResponse;
import com.yms.auth.dto.PolicyResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 현재 정책 버전의 조회와 인증된 계정의 동의를 처리한다. */
@RestController
@RequestMapping("/api/auth/policy")
public class PolicyAuthController {
    private final PolicyConsentService consent;

    /** 정책 버전과 최초 동의 기록을 제공하는 서비스를 받는다. */
    public PolicyAuthController(PolicyConsentService consent) {
        this.consent = consent;
    }

    /** 로그인에 관계없이 현재 정책 버전과 공개 문서 경로를 반환한다. */
    @GetMapping
    public ResponseEntity<ApiResponse<PolicyResponse>> policy() {
        PolicyResponse policy = new PolicyResponse(consent.currentVersion(), "/terms", "/privacy");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(policy));
    }

    /** 같은 세션의 쿠키와 액세스 토큰으로 현재 정책에 동의한다. */
    @PostMapping("/accept")
    public ResponseEntity<ApiResponse<PolicyAcceptanceResponse>> accept(@AuthenticationPrincipal YmsPrincipal principal,
            HttpServletRequest request, @RequestBody PolicyAcceptanceRequest body) {
        String version = body.validatedVersion();
        Instant acceptedAt = consent.acceptCurrent(principal, AuthHttpSupport.sessionCookie(request), version);
        PolicyAcceptanceResponse result = new PolicyAcceptanceResponse(version, acceptedAt);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(result));
    }
}
