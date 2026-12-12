package com.yms.user.entity;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;

/** 사용자별 정책 버전 동의입니다. */
@Entity
@Table(name = "user_policy_consents")
public class UserPolicyConsent {

    @EmbeddedId
    private UserPolicyConsentId id;

    @Column(name = "accepted_at", nullable = false, columnDefinition = "DATETIME(3)")
    private Instant acceptedAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", insertable = false, updatable = false)
    private User user;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected UserPolicyConsent() {
    }

    /**
     * 현재 사용자의 정책 동의를 기록합니다.
     *
     * @param id 사용자 ID와 동의 정책 버전
     * @param acceptedAt 해당 버전 최초 동의 시각(UTC)
     */
    public UserPolicyConsent(UserPolicyConsentId id, Instant acceptedAt) {
        this.id = id;
        this.acceptedAt = acceptedAt;
    }

    /**
     * 행의 복합 식별자를 반환합니다.
     *
     * @return 복합 식별자
     */
    public UserPolicyConsentId getId() {
        return id;
    }

    /**
     * 해당 버전 최초 동의 시각(UTC) 값을 반환합니다.
     *
     * @return 해당 버전 최초 동의 시각(UTC)
     */
    public Instant getAcceptedAt() {
        return acceptedAt;
    }

    /**
     * 인증 사용자 ID 참조를 반환합니다.
     *
     * @return 인증 사용자 ID
     */
    public User getUser() {
        return user;
    }
}
