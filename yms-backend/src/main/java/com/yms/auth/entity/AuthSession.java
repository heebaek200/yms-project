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

/** 브라우저 로그인 세션입니다. */
@Entity
@Table(name = "auth_sessions")
public class AuthSession {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "auth_session_id", nullable = false)
    private Long authSessionId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "session_token_hash", nullable = false, columnDefinition = "BINARY(32)")
    private byte[] sessionTokenHash;

    @Column(name = "session_context", nullable = false, columnDefinition = "BINARY(16)")
    private byte[] sessionContext;

    @Column(name = "auth_method", nullable = false, length = 20)
    private String authMethod;

    @Column(name = "created_at", nullable = false, columnDefinition = "DATETIME")
    private Instant createdAt;

    @Column(name = "last_activity_at", nullable = false, columnDefinition = "DATETIME")
    private Instant lastActivityAt;

    @Column(name = "revoked_at", columnDefinition = "DATETIME")
    private Instant revokedAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", insertable = false, updatable = false)
    private User user;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected AuthSession() {
    }

    /**
     * 브라우저 로그인 세션을 시작합니다.
     *
     * @param userId 인증 사용자
     * @param sessionTokenHash 세션 쿠키 값의 SHA-256 해시
     * @param sessionContext 액세스 토큰 응답에 제공하는 비밀이 아닌 세션 구분값
     * @param authMethod EMAIL_PASSWORD / GOOGLE
     * @param createdAt 최초 인증 시각
     */
    public AuthSession(
            Long userId,
            byte[] sessionTokenHash,
            byte[] sessionContext,
            String authMethod,
            Instant createdAt) {
        this.userId = userId;
        this.sessionTokenHash = sessionTokenHash.clone();
        this.sessionContext = sessionContext.clone();
        this.authMethod = authMethod;
        this.createdAt = createdAt;
        this.lastActivityAt = createdAt;
    }

    /**
     * 브라우저 로그인 세션 ID 값을 반환합니다.
     *
     * @return 브라우저 로그인 세션 ID
     */
    public Long getAuthSessionId() {
        return authSessionId;
    }

    /**
     * 인증 사용자 값을 반환합니다.
     *
     * @return 인증 사용자
     */
    public Long getUserId() {
        return userId;
    }

    /**
     * 세션 쿠키 값의 SHA-256 해시 값을 반환합니다.
     *
     * @return 세션 쿠키 값의 SHA-256 해시
     */
    public byte[] getSessionTokenHash() {
        return sessionTokenHash.clone();
    }

    /**
     * 액세스 토큰 응답에 제공하는 비밀이 아닌 세션 구분값 값을 반환합니다.
     *
     * @return 액세스 토큰 응답에 제공하는 비밀이 아닌 세션 구분값
     */
    public byte[] getSessionContext() {
        return sessionContext.clone();
    }

    /**
     * EMAIL_PASSWORD / GOOGLE 값을 반환합니다.
     *
     * @return EMAIL_PASSWORD / GOOGLE
     */
    public String getAuthMethod() {
        return authMethod;
    }

    /**
     * 최초 인증 시각 값을 반환합니다.
     *
     * @return 최초 인증 시각
     */
    public Instant getCreatedAt() {
        return createdAt;
    }

    /**
     * 마지막 활동 시각 값을 반환합니다.
     *
     * @return 마지막 활동 시각
     */
    public Instant getLastActivityAt() {
        return lastActivityAt;
    }

    /**
     * 로그아웃 또는 새 브라우저 세션 발급으로 폐기한 시각 값을 반환합니다.
     *
     * @return 로그아웃 또는 새 브라우저 세션 발급으로 폐기한 시각
     */
    public Instant getRevokedAt() {
        return revokedAt;
    }

    /**
     * 이전 값보다 나중인 인증 활동의 시각을 기록합니다.
     *
     * @param occurredAt 인증 활동의 UTC 시각
     */
    public void recordActivity(Instant occurredAt) {
        if (occurredAt.isAfter(lastActivityAt)) {
            lastActivityAt = occurredAt;
        }
    }

    /**
     * 서버 세션을 폐기하고 최초 폐기 시각을 보존합니다.
     *
     * @param occurredAt 폐기 처리 UTC 시각
     */
    public void revoke(Instant occurredAt) {
        if (revokedAt == null) {
            revokedAt = occurredAt;
        }
    }

    /**
     * 인증 사용자 참조를 반환합니다.
     *
     * @return 인증 사용자
     */
    public User getUser() {
        return user;
    }
}
