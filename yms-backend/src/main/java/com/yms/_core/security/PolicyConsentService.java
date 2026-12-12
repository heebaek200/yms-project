package com.yms._core.security;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.auth.service.SessionService;
import com.yms.user.entity.User;
import com.yms.user.entity.UserPolicyConsent;
import com.yms.user.entity.UserPolicyConsentId;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 적용 중인 정책 버전에 대한 업무 진입 조건을 REST와 STOMP에 제공한다. */
@Service
public class PolicyConsentService {
    private final EntityManager entityManager;
    private final SessionService sessions;
    private final Clock clock;
    private final String currentVersion;

    /** 현재 정책 버전을 사용해 저장된 동의를 조회한다. */
    public PolicyConsentService(EntityManager entityManager, SessionService sessions, Clock clock,
            @Value("${yms.policy-version}") String currentVersion) {
        this.entityManager = entityManager;
        this.sessions = sessions;
        this.clock = clock;
        this.currentVersion = currentVersion;
    }

    /** 현재 정책 버전을 반환한다. */
    public String currentVersion() {
        return currentVersion;
    }

    /** 미동의 또는 이전 버전 동의의 업무 요청을 403 오류로 거부한다. */
    @Transactional(readOnly = true)
    public void requireCurrent(long userId) {
        if (!acceptedCurrent(userId)) {
            throw new ApiException(ApiErrorCode.POLICY_CONSENT_REQUIRED);
        }
    }

    /** 현재 버전에 대한 동의가 저장되어 있는지 확인한다. */
    @Transactional(readOnly = true)
    public boolean acceptedCurrent(long userId) {
        return !entityManager.createQuery("""
                select c.id.userId from UserPolicyConsent c
                where c.id.userId = :userId and c.id.policyVersion = :version
                """, Long.class).setParameter("userId", userId)
                .setParameter("version", currentVersion).setMaxResults(1).getResultList().isEmpty();
    }

    /** 계정의 현재 정책 동의를 기록하고 언제나 최초 동의 시각을 반환한다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Instant acceptCurrent(YmsPrincipal principal, String cookie, String version) {
        // 같은 계정의 여러 세션이 최초 동의를 요청해도 한 행만 생성한다.
        if (entityManager.find(User.class, principal.userId(), LockModeType.PESSIMISTIC_WRITE) == null) {
            throw new ApiException(ApiErrorCode.UNAUTHORIZED_SESSION);
        }
        sessions.requireMatchingCookieForWrite(cookie, principal);
        if (!currentVersion.equals(version)) {
            throw new ApiException(ApiErrorCode.POLICY_VERSION_CHANGED);
        }
        UserPolicyConsentId id = new UserPolicyConsentId(principal.userId(), version);
        UserPolicyConsent consent = entityManager.find(UserPolicyConsent.class, id);
        if (consent != null) {
            return consent.getAcceptedAt();
        }
        Instant acceptedAt = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        entityManager.persist(new UserPolicyConsent(id, acceptedAt));
        return acceptedAt;
    }
}
