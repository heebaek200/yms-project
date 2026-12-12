package com.yms.auth.service;

import java.net.InetAddress;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.auth.entity.AuthSession;
import com.yms.auth.entity.AuthSessionIssuance;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 브라우저의 진행 중 발급과 복구 요청을 같은 발급 시도 행에서 직렬화한다. */
@Service
public class SessionIssuanceService {
    private static final int TOKEN_BYTES = 32;
    private static final Duration LIFETIME = Duration.ofMinutes(2);

    private final EntityManager entityManager;
    private final Clock clock;
    private final AuthRateLimitService limits;
    private final ApplicationEventPublisher events;

    /** 발급 준비, 정리와 결과 세션 폐기에 필요한 저장소와 시간을 받는다. */
    public SessionIssuanceService(EntityManager entityManager, Clock clock, AuthRateLimitService limits,
            ApplicationEventPublisher events) {
        this.entityManager = entityManager;
        this.clock = clock;
        this.limits = limits;
        this.events = events;
    }

    /** 신뢰할 수 있는 요청 IP의 한도를 기록하고 2분 동안 유효한 발급 시도를 만든다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public String prepare(InetAddress clientIp) {
        limits.reserveSessionIssuance(clientIp);
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        byte[] token = OpaqueTokens.randomBytes(TOKEN_BYTES);
        entityManager.persist(new AuthSessionIssuance(OpaqueTokens.hash(token), now, now.plus(LIFETIME)));
        return OpaqueTokens.encode(token);
    }

    /** 수신하지 못한 시도는 취소하고, 그 시도로 발급된 미수신 세션만 폐기한다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void resolve(String issuanceToken, String currentSessionCookie) {
        AuthSessionIssuance issuance = find(issuanceToken, LockModeType.PESSIMISTIC_WRITE);
        if (issuance == null) {
            return;
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        if (issuance.getFinalizedAt() == null) {
            issuance.finalizeIssuance(now, null);
            return;
        }
        if (issuance.getAuthSessionId() == null) {
            return;
        }
        AuthSession issued = entityManager.find(AuthSession.class, issuance.getAuthSessionId(),
                LockModeType.PESSIMISTIC_WRITE);
        if (issued == null || issued.getRevokedAt() != null) {
            return;
        }
        byte[] suppliedCookie = OpaqueTokens.decodeOrNull(currentSessionCookie, TOKEN_BYTES);
        if (suppliedCookie == null || !MessageDigest.isEqual(OpaqueTokens.hash(suppliedCookie),
                issued.getSessionTokenHash())) {
            issued.revoke(now);
            events.publishEvent(new SessionRevoked(issued.getAuthSessionId()));
        }
    }

    /** 자격 확인 전에 발급 시도의 유효성을 읽고, 실제 쓰기에서는 같은 조건을 잠금 후 다시 검사합니다. */
    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public void verifyOpen(String issuanceToken) {
        requireOpen(find(issuanceToken, LockModeType.NONE));
    }

    AuthSessionIssuance lockOpen(String token) {
        return requireOpen(find(token, LockModeType.PESSIMISTIC_WRITE));
    }

    private AuthSessionIssuance requireOpen(AuthSessionIssuance issuance) {
        if (issuance == null || issuance.getFinalizedAt() != null || !clock.instant().isBefore(issuance.getExpiresAt())) {
            throw new ApiException(ApiErrorCode.AUTH_SESSION_CHANGED);
        }
        return issuance;
    }

    private AuthSessionIssuance find(String token, LockModeType lock) {
        byte[] bytes = OpaqueTokens.decodeOrNull(token, TOKEN_BYTES);
        if (bytes == null) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        return entityManager.createQuery("select i from AuthSessionIssuance i where i.tokenHash = :hash",
                        AuthSessionIssuance.class)
                .setParameter("hash", OpaqueTokens.hash(bytes))
                .setLockMode(lock)
                .getResultList().stream().findFirst().orElse(null);
    }
}
