package com.yms.auth.repository;

import com.yms.auth.entity.AuthAccessToken;
import org.springframework.data.jpa.repository.JpaRepository;

/** 서버 세션의 액세스 토큰의 기본 저장과 조회를 제공합니다. */
public interface AuthAccessTokenRepository extends JpaRepository<AuthAccessToken, Long> {
}
