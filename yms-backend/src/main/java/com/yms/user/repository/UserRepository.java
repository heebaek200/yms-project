package com.yms.user.repository;

import java.util.Optional;

import com.yms.user.entity.User;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 소유 확인을 마친 사용자 계정의 기본 저장과 조회를 제공합니다. */
public interface UserRepository extends JpaRepository<User, Long> {
    /** 정규화된 이메일과 정확히 일치하는 계정을 조회합니다. */
    Optional<User> findByEmail(String normalizedEmail);

    /** 새 세션의 계정 외래키를 확인할 행을 기존 세션보다 먼저 공유 잠금으로 조회합니다. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT account FROM User account WHERE account.userId = :userId")
    Optional<User> findForSessionIssue(@Param("userId") long userId);
}
