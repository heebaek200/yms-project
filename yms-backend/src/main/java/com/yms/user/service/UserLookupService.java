package com.yms.user.service;

import java.util.Optional;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Exposes an account-existence check without sharing user entities across domains. */
@Service
public class UserLookupService {

    private final EntityManager users;

    /** Receives the persistence context used for the cross-domain existence check. */
    public UserLookupService(EntityManager users) {
        this.users = users;
    }

    /** Returns whether the normalized login email already has an account. */
    @Transactional(readOnly = true)
    public boolean existsByEmail(String normalizedEmail) {
        return !users.createQuery("SELECT 1 FROM User account WHERE account.email = :email", Integer.class)
                .setParameter("email", normalizedEmail)
                .setMaxResults(1)
                .getResultList().isEmpty();
    }

    /** 정규화 이메일과 일치하는 계정의 식별자 및 공개 프로필 값을 조회합니다. */
    @Transactional(readOnly = true)
    public Optional<AccountSummary> findAccountByEmail(String normalizedEmail) {
        return users.createQuery("""
                SELECT account.userId, account.email, account.name FROM User account WHERE account.email = :email
                """, Object[].class).setParameter("email", normalizedEmail).getResultList().stream()
                .findFirst().map(UserLookupService::summary);
    }

    /** 인증 사용자 계정의 식별자 및 공개 프로필 값을 반환합니다. */
    @Transactional(readOnly = true)
    public AccountSummary requireAccount(long userId) {
        return users.createQuery("""
                SELECT account.userId, account.email, account.name FROM User account WHERE account.userId = :userId
                """, Object[].class).setParameter("userId", userId).getResultList().stream()
                .findFirst().map(UserLookupService::summary)
                .orElseThrow(() -> new ApiException(ApiErrorCode.UNAUTHORIZED_SESSION));
    }

    private static AccountSummary summary(Object[] values) {
        return new AccountSummary((Long) values[0], (String) values[1], (String) values[2]);
    }

    /** 권한 판정에 필요한 확인된 계정 식별자와 표시 값을 제공합니다. */
    public record AccountSummary(long userId, String email, String name) {
    }
}
