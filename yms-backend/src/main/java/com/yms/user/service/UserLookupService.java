package com.yms.user.service;

import java.util.Optional;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.user.repository.UserRepository;
import com.yms.user.repository.UserRepository.AccountProjection;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 다른 도메인에 계정의 존재 여부와 인증·초대에 필요한 요약 값을 제공합니다. */
@Service
public class UserLookupService {

    private final UserRepository users;

    /** 계정의 존재 여부와 요약 값을 조회할 저장소를 받습니다. */
    public UserLookupService(UserRepository users) {
        this.users = users;
    }

    /** 정규화한 로그인 이메일로 등록된 계정이 있는지 확인합니다. */
    @Transactional(readOnly = true)
    public boolean existsByEmail(String normalizedEmail) {
        return users.existsByEmail(normalizedEmail);
    }

    /** 정규화 이메일과 일치하는 계정의 식별자 및 공개 프로필 값을 조회합니다. */
    @Transactional(readOnly = true)
    public Optional<AccountSummary> findAccountByEmail(String normalizedEmail) {
        return users.findAccountByEmail(normalizedEmail).map(UserLookupService::summary);
    }

    /** 인증 사용자 계정의 식별자 및 공개 프로필 값을 반환합니다. */
    @Transactional(readOnly = true)
    public AccountSummary requireAccount(long userId) {
        return users.findAccountById(userId).map(UserLookupService::summary)
                .orElseThrow(() -> new ApiException(ApiErrorCode.UNAUTHORIZED_SESSION));
    }

    private static AccountSummary summary(AccountProjection account) {
        return new AccountSummary(account.getUserId(), account.getEmail(), account.getName());
    }

    /** 권한 판정에 필요한 확인된 계정 식별자와 표시 값을 제공합니다. */
    public record AccountSummary(long userId, String email, String name) {
    }
}
