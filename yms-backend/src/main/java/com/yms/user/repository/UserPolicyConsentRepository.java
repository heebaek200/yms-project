package com.yms.user.repository;

import com.yms.user.entity.UserPolicyConsent;
import com.yms.user.entity.UserPolicyConsentId;
import org.springframework.data.jpa.repository.JpaRepository;

/** 사용자별 정책 버전 동의의 기본 저장과 조회를 제공합니다. */
public interface UserPolicyConsentRepository extends JpaRepository<UserPolicyConsent, UserPolicyConsentId> {
}
