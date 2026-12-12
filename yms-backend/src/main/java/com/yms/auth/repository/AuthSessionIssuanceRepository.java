package com.yms.auth.repository;

import com.yms.auth.entity.AuthSessionIssuance;
import org.springframework.data.jpa.repository.JpaRepository;

/** 서버 세션 발급 시도의 기본 저장과 조회를 제공합니다. */
public interface AuthSessionIssuanceRepository extends JpaRepository<AuthSessionIssuance, Long> {
}
