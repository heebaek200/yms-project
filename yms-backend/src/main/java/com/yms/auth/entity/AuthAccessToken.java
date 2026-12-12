package com.yms.auth.entity;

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

/** 서버 세션의 액세스 토큰입니다. */
@Entity
@Table(name = "auth_access_tokens")
public class AuthAccessToken {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "auth_access_token_id", nullable = false)
    private Long authAccessTokenId;

    @Column(name = "auth_session_id", nullable = false)
    private Long authSessionId;

    @Column(name = "token_hash", nullable = false, columnDefinition = "BINARY(32)")
    private byte[] tokenHash;

    @Column(name = "expires_at", nullable = false, columnDefinition = "DATETIME")
    private Instant expiresAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "auth_session_id", insertable = false, updatable = false)
    private AuthSession authSession;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected AuthAccessToken() {
    }

    /**
     * 서버 세션에 연결할 단기 액세스 토큰을 생성합니다.
     *
     * @param authSessionId 발급에 사용한 서버 세션
     * @param tokenHash 액세스 토큰의 SHA-256 해시
     * @param expiresAt 액세스 토큰 만료 시각
     */
    public AuthAccessToken(Long authSessionId, byte[] tokenHash, Instant expiresAt) {
        this.authSessionId = authSessionId;
        this.tokenHash = tokenHash.clone();
        this.expiresAt = expiresAt;
    }

    /**
     * 액세스 토큰 ID 값을 반환합니다.
     *
     * @return 액세스 토큰 ID
     */
    public Long getAuthAccessTokenId() {
        return authAccessTokenId;
    }

    /**
     * 발급에 사용한 서버 세션 값을 반환합니다.
     *
     * @return 발급에 사용한 서버 세션
     */
    public Long getAuthSessionId() {
        return authSessionId;
    }

    /**
     * 액세스 토큰의 SHA-256 해시 값을 반환합니다.
     *
     * @return 액세스 토큰의 SHA-256 해시
     */
    public byte[] getTokenHash() {
        return tokenHash.clone();
    }

    /**
     * 액세스 토큰 만료 시각 값을 반환합니다.
     *
     * @return 액세스 토큰 만료 시각
     */
    public Instant getExpiresAt() {
        return expiresAt;
    }

    /**
     * 발급에 사용한 서버 세션 참조를 반환합니다.
     *
     * @return 발급에 사용한 서버 세션
     */
    public AuthSession getAuthSession() {
        return authSession;
    }
}
