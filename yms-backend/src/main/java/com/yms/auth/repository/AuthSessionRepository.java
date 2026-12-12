package com.yms.auth.repository;

import com.yms.auth.entity.AuthSession;
import org.springframework.data.jpa.repository.JpaRepository;

/** 브라우저 로그인 세션의 기본 저장과 조회를 제공합니다. */
public interface AuthSessionRepository extends JpaRepository<AuthSession, Long> {
}
