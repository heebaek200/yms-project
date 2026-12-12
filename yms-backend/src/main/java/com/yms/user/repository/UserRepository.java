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

    /** 정규화된 이메일과 정확히 일치하는 계정이 있는지 확인합니다. */
    boolean existsByEmail(String normalizedEmail);

    /** 정규화된 이메일로 인증·초대에 필요한 계정 요약을 조회합니다. */
    @Query("""
            SELECT account.userId AS userId, account.email AS email, account.name AS name
              FROM User account
             WHERE account.email = :email
            """)
    Optional<AccountProjection> findAccountByEmail(@Param("email") String normalizedEmail);

    /** 계정 ID로 인증에 필요한 계정 요약을 조회합니다. */
    @Query("""
            SELECT account.userId AS userId, account.email AS email, account.name AS name
              FROM User account
             WHERE account.userId = :userId
            """)
    Optional<AccountProjection> findAccountById(@Param("userId") long userId);

    /** 새 세션의 계정 외래키를 확인할 행을 기존 세션보다 먼저 공유 잠금으로 조회합니다. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT account FROM User account WHERE account.userId = :userId")
    Optional<User> findForSessionIssue(@Param("userId") long userId);

    /** 프로필과 역할 변경을 직렬화할 사용자 행을 쓰기 잠금으로 조회합니다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT account FROM User account WHERE account.userId = :userId")
    Optional<User> findForProfileUpdate(@Param("userId") long userId);

    /** 인증과 초대에 사용하는 계정 식별자 및 표시 값만 노출합니다. */
    interface AccountProjection {
        /** 계정의 식별자를 반환합니다. */
        long getUserId();

        /** 소유 확인을 마친 이메일을 반환합니다. */
        String getEmail();

        /** 계정의 표시 이름을 반환합니다. */
        String getName();
    }
}
