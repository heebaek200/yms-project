package com.yms.user.repository;

import com.yms.user.entity.UserRole;
import org.springframework.data.jpa.repository.JpaRepository;

/** 사용자별 전문 역할의 기본 저장과 조회를 제공합니다. */
public interface UserRoleRepository extends JpaRepository<UserRole, Long> {
}
