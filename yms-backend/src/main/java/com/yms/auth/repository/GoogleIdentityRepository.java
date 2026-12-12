package com.yms.auth.repository;

import com.yms.auth.entity.GoogleIdentity;
import org.springframework.data.jpa.repository.JpaRepository;

/** 사용자에 연결된 Google 신원의 기본 저장과 조회를 제공합니다. */
public interface GoogleIdentityRepository extends JpaRepository<GoogleIdentity, Long> {
}
