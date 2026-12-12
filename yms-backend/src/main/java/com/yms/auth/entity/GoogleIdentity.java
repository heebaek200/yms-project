package com.yms.auth.entity;

import com.yms.user.entity.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;

/** 사용자에 연결된 Google 신원입니다. */
@Entity
@Table(name = "google_identities")
public class GoogleIdentity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "google_identity_id", nullable = false)
    private Long googleIdentityId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "issuer", nullable = false, length = 64)
    private String issuer;

    @Column(name = "subject", nullable = false, length = 255)
    private String subject;

    @Column(name = "created_at", nullable = false, columnDefinition = "DATETIME")
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", insertable = false, updatable = false)
    private User user;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected GoogleIdentity() {
    }

    /**
     * 사용자에게 검증된 Google 신원을 연결합니다.
     *
     * @param userId 연결된 YMS 사용자
     * @param issuer 정규화된 Google 토큰 발급자
     * @param subject Google 토큰의 sub
     * @param createdAt 연결 시각
     */
    public GoogleIdentity(Long userId, String issuer, String subject, Instant createdAt) {
        this.userId = userId;
        this.issuer = issuer;
        this.subject = subject;
        this.createdAt = createdAt;
    }

    /**
     * Google 연결 ID 값을 반환합니다.
     *
     * @return Google 연결 ID
     */
    public Long getGoogleIdentityId() {
        return googleIdentityId;
    }

    /**
     * 연결된 YMS 사용자 값을 반환합니다.
     *
     * @return 연결된 YMS 사용자
     */
    public Long getUserId() {
        return userId;
    }

    /**
     * 정규화된 Google 토큰 발급자 값을 반환합니다.
     *
     * @return 정규화된 Google 토큰 발급자
     */
    public String getIssuer() {
        return issuer;
    }

    /**
     * Google 토큰의 sub 값을 반환합니다.
     *
     * @return Google 토큰의 sub
     */
    public String getSubject() {
        return subject;
    }

    /**
     * 연결 시각 값을 반환합니다.
     *
     * @return 연결 시각
     */
    public Instant getCreatedAt() {
        return createdAt;
    }

    /**
     * 연결된 YMS 사용자 참조를 반환합니다.
     *
     * @return 연결된 YMS 사용자
     */
    public User getUser() {
        return user;
    }
}
