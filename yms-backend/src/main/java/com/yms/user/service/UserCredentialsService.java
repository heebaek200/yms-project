package com.yms.user.service;

import java.time.Instant;
import java.util.Optional;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.user.entity.User;
import com.yms.user.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 인증 흐름에서 사용할 계정 자격 정보와 계정 등록을 제공합니다. */
@Service
public class UserCredentialsService {
    private final UserRepository users;

    /** 계정의 조회와 저장에 사용할 Repository를 받습니다. */
    public UserCredentialsService(UserRepository users) {
        this.users = users;
    }

    /** 정규화된 이메일에 해당하는 계정의 ID와 비밀번호 해시를 조회합니다. */
    @Transactional(readOnly = true)
    public Optional<PasswordAccount> findPasswordAccount(String normalizedEmail) {
        return users.findByEmail(normalizedEmail)
                .map(user -> new PasswordAccount(user.getUserId(), user.getPasswordHash()));
    }

    /** 세션 교체 트랜잭션에서 기존 세션을 잠그기 전에 발급 대상 계정을 공유 잠금으로 확인합니다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockForSessionIssue(long userId) {
        users.findForSessionIssue(userId).orElseThrow(() -> new ApiException(ApiErrorCode.UNAUTHORIZED_SESSION));
    }

    /**
     * 이메일 소유를 확인한 계정을 인증 트랜잭션 안에 등록합니다.
     *
     * @param email 정규화된 계정 이메일
     * @param passwordHash 이메일 가입의 BCrypt 해시 또는 Google 가입의 null
     * @param name 표시할 사용자 이름
     * @param createdAt 계정 등록 시각
     * @return 저장된 계정 ID
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public long register(String email, String passwordHash, String name, Instant createdAt) {
        return users.saveAndFlush(new User(email, passwordHash, name, createdAt)).getUserId();
    }

    /** 이메일·비밀번호 인증에 사용하는 조회 결과입니다. */
    public record PasswordAccount(long userId, String passwordHash) {
        /** 자격 정보를 진단 문자열에 포함하지 않습니다. */
        @Override
        public String toString() {
            return "PasswordAccount";
        }
    }
}
