package com.yms.user.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serial;
import java.io.Serializable;
import java.util.Objects;

/** 사용자별 정책 버전 동의의 복합 식별자입니다. */
@Embeddable
public class UserPolicyConsentId implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "policy_version", nullable = false, length = 32)
    private String policyVersion;

    /** JPA가 저장된 식별자를 복원할 때 사용합니다. */
    protected UserPolicyConsentId() {
    }

    /**
     * 복합 식별자를 구성합니다.
     *
     * @param userId 인증 사용자 ID
     * @param policyVersion 이용약관과 개인정보 처리방침의 공통 배포 버전
     */
    public UserPolicyConsentId(Long userId, String policyVersion) {
        this.userId = userId;
        this.policyVersion = policyVersion;
    }

    /**
     * 인증 사용자 ID 값을 반환합니다.
     *
     * @return 인증 사용자 ID
     */
    public Long getUserId() {
        return userId;
    }

    /**
     * 이용약관과 개인정보 처리방침의 공통 배포 버전 값을 반환합니다.
     *
     * @return 이용약관과 개인정보 처리방침의 공통 배포 버전
     */
    public String getPolicyVersion() {
        return policyVersion;
    }

    /**
     * 키 값을 기준으로 같은 행의 식별자인지 비교합니다.
     *
     * @param other 비교할 객체
     * @return 키 값이 같으면 true
     */
    @Override
    public boolean equals(Object other) {
        return other instanceof UserPolicyConsentId id
                && Objects.equals(userId, id.userId)
                && Objects.equals(policyVersion, id.policyVersion);
    }

    /**
     * 키 값을 기반으로 해시 코드를 계산합니다.
     *
     * @return 복합 키의 해시 코드
     */
    @Override
    public int hashCode() {
        return Objects.hash(userId, policyVersion);
    }
}
