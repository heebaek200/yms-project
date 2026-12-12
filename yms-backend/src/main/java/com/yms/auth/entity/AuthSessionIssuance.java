package com.yms.auth.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import java.time.Instant;

/** 서버 세션 발급 시도입니다. */
@Entity
@Table(name = "auth_session_issuances")
public class AuthSessionIssuance {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "auth_session_issuance_id", nullable = false)
    private Long authSessionIssuanceId;

    @Column(name = "token_hash", nullable = false, columnDefinition = "BINARY(32)")
    private byte[] tokenHash;

    @Column(name = "created_at", nullable = false, columnDefinition = "DATETIME")
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false, columnDefinition = "DATETIME")
    private Instant expiresAt;

    @Column(name = "finalized_at", columnDefinition = "DATETIME")
    private Instant finalizedAt;

    @Column(name = "auth_session_id")
    private Long authSessionId;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "auth_session_id", insertable = false, updatable = false)
    private AuthSession authSession;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected AuthSessionIssuance() {
    }

    /**
     * 새로운 세션 발급 시도를 준비합니다.
     *
     * @param tokenHash 발급 시도 토큰의 SHA-256 해시
     * @param createdAt 준비 시각
     * @param expiresAt 발급 승인 만료 시각
     */
    public AuthSessionIssuance(byte[] tokenHash, Instant createdAt, Instant expiresAt) {
        this.tokenHash = tokenHash.clone();
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

    /**
     * 발급 시도 ID 값을 반환합니다.
     *
     * @return 발급 시도 ID
     */
    public Long getAuthSessionIssuanceId() {
        return authSessionIssuanceId;
    }

    /**
     * 발급 시도 토큰의 SHA-256 해시 값을 반환합니다.
     *
     * @return 발급 시도 토큰의 SHA-256 해시
     */
    public byte[] getTokenHash() {
        return tokenHash.clone();
    }

    /**
     * 준비 시각 값을 반환합니다.
     *
     * @return 준비 시각
     */
    public Instant getCreatedAt() {
        return createdAt;
    }

    /**
     * 발급 승인 만료 시각 값을 반환합니다.
     *
     * @return 발급 승인 만료 시각
     */
    public Instant getExpiresAt() {
        return expiresAt;
    }

    /**
     * 세션 발급 값을 반환합니다.
     *
     * @return 세션 발급
     */
    public Instant getFinalizedAt() {
        return finalizedAt;
    }

    /**
     * 발급 결과에 연결된 세션 값을 반환합니다.
     *
     * @return 발급 결과에 연결된 세션
     */
    public Long getAuthSessionId() {
        return authSessionId;
    }

    /**
     * 배타 잠금을 얻은 발급 시도를 종료하고 발급 결과를 기록합니다.
     *
     * @param finalizedAt 발급 또는 종료 UTC 시각
     * @param authSessionId 발급한 서버 세션 ID. 세션을 발급하지 않은 경우 null
     */
    public void finalizeIssuance(Instant finalizedAt, Long authSessionId) {
        this.finalizedAt = finalizedAt;
        this.authSessionId = authSessionId;
    }

    /**
     * 발급 결과에 연결된 세션 참조를 반환합니다.
     *
     * @return 발급 결과에 연결된 세션 또는 연결되지 않은 경우 null
     */
    public AuthSession getAuthSession() {
        return authSession;
    }
}
