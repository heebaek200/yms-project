package com.yms._core.security;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 적용 중인 정책 버전에 대한 업무 진입 조건을 REST와 STOMP에 제공한다. */
@Service
public class PolicyConsentService {
    private final EntityManager entityManager;
    private final String currentVersion;

    /** 현재 정책 버전을 사용해 저장된 동의를 조회한다. */
    public PolicyConsentService(EntityManager entityManager, @Value("${yms.policy-version}") String currentVersion) {
        this.entityManager = entityManager;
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
}
