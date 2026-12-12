package com.yms.auth.repository;

import com.yms.auth.entity.GoogleIdentity;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** 사용자에 연결된 Google 신원의 기본 저장과 조회를 제공합니다. */
public interface GoogleIdentityRepository extends JpaRepository<GoogleIdentity, Long> {
    /** 사용자에게 연결된 Google 신원이 있는지 확인합니다. */
    boolean existsByUserId(long userId);

    /** 검증한 발급자와 대소문자를 구분하는 Google sub로 연결을 조회합니다. */
    Optional<GoogleIdentity> findByIssuerAndSubject(String issuer, String subject);

    /** 사용자에게 이미 연결된 해당 발급자의 Google 신원을 조회합니다. */
    Optional<GoogleIdentity> findByUserIdAndIssuer(long userId, String issuer);
}
