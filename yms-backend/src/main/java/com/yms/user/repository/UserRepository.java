package com.yms.user.repository;

import com.yms.user.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;

/** 소유 확인을 마친 사용자 계정의 기본 저장과 조회를 제공합니다. */
public interface UserRepository extends JpaRepository<User, Long> {
}
