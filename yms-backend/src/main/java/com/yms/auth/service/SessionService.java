package com.yms.auth.service;

import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.security.YmsPrincipal;
import com.yms.auth.entity.AuthAccessToken;
import com.yms.auth.entity.AuthSession;
import com.yms.auth.entity.AuthSessionIssuance;
import com.yms.user.service.UserCredentialsService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 브라우저의 불투명 세션과 REST·STOMP 액세스 토큰의 유효 범위를 관리한다. */
@Service
public class SessionService {
    private static final int TOKEN_BYTES = 32;
    private static final int CONTEXT_BYTES = 16;
    private static final String BEARER = "Bearer ";
    private static final Duration ACCESS_LIFETIME = Duration.ofMinutes(15);
    static final Duration IDLE_LIFETIME = Duration.ofHours(1);
    static final Duration SESSION_LIFETIME = Duration.ofHours(8);

    private final EntityManager entityManager;
    private final Clock clock;
    private final SessionIssuanceService issuances;
    private final ApplicationEventPublisher events;
    private final UserCredentialsService credentials;

    /** 세션과 발급 시도 저장소를 동일한 DB 트랜잭션에서 사용한다. */
    public SessionService(EntityManager entityManager, Clock clock, SessionIssuanceService issuances,
            ApplicationEventPublisher events, UserCredentialsService credentials) {
        this.entityManager = entityManager;
        this.clock = clock;
        this.issuances = issuances;
        this.events = events;
        this.credentials = credentials;
    }

    /** 가입 등 상위 작업의 시작에서 발급 시도를 잠근 상태로 유지한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireOpenIssuance(String issuanceToken) {
        issuances.lockOpen(issuanceToken);
    }

    /**
     * 자격 검증 전에 현재 쿠키가 가리키는 활성 세션을 기록한다.
     *
     * @param previousCookie 인증 요청에 첨부된 기존 브라우저 쿠키
     * @return 발급 시 다시 검증할 교체 대상
     */
    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public ReplacementContext captureReplacement(String previousCookie) {
        return new ReplacementContext(observeActiveSessionId(previousCookie));
    }

    /**
     * 유효한 브라우저 세션이 있는 경우 비로그인 Google 인증 요청을 거부합니다.
     *
     * @param cookie 요청에 포함된 서버 세션 쿠키
     * @throws ApiException 활성 세션이 있을 때
     */
    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public void requireAnonymous(String cookie) {
        if (observeActiveSessionId(cookie) != null) {
            throw new ApiException(ApiErrorCode.AUTH_SESSION_CHANGED);
        }
    }

    /**
     * Google 연결 시도의 시작 시점에 쿠키와 이메일 로그인 Bearer의 동일 세션을 확인합니다.
     *
     * @param cookie 요청에 포함된 서버 세션 쿠키
     * @param principal 액세스 토큰으로 인증한 사용자
     * @return 콜백에 바인딩할 세션 구분값
     */
    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public String emailLinkContext(String cookie, YmsPrincipal principal) {
        AuthSession session = findByCookie(cookie, LockModeType.NONE);
        if (principal == null || !activeEmailSession(session, principal.userId())
                || session.getAuthSessionId() != principal.sessionId()) {
            throw new ApiException(ApiErrorCode.UNAUTHORIZED_SESSION);
        }
        return OpaqueTokens.encode(session.getSessionContext());
    }

    /**
     * 원래 사용자의 이메일 로그인 세션을 잠가 Google 연결 커밋까지 교체 및 로그아웃을 직렬화합니다.
     *
     * @param cookie 콜백의 서버 세션 쿠키
     * @param userId 연결을 시작한 사용자 ID
     * @param context 연결을 시작한 세션의 구분값
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireEmailLinkSession(String cookie, long userId, String context) {
        AuthSession session = findByCookie(cookie, LockModeType.PESSIMISTIC_WRITE);
        byte[] expected = OpaqueTokens.decodeOrNull(context, CONTEXT_BYTES);
        if (!activeEmailSession(session, userId) || expected == null
                || !MessageDigest.isEqual(session.getSessionContext(), expected)) {
            throw new ApiException(ApiErrorCode.UNAUTHORIZED_SESSION);
        }
    }

    /**
     * 자격 검증이 끝난 사용자에게 기존 세션 교체와 새 세션 발급을 하나의 변경으로 적용한다.
     *
     * @param issuanceToken 준비 단계가 반환한 발급 시도 토큰
     * @param replacement 자격 검증 전에 기록한 교체 대상
     * @param userId 자격 검증을 마친 사용자 ID
     * @param authMethod 검증한 인증 방식
     * @return 새 세션의 발급 결과
     * @throws ApiException 발급 시도가 끝났거나 기존 활성 세션을 교체할 수 없을 때
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public SessionGrant issue(String issuanceToken, ReplacementContext replacement, long userId, String authMethod) {
        Long priorId = Objects.requireNonNull(replacement, "Capture the session before verifying credentials").sessionId;
        if (!"EMAIL_PASSWORD".equals(authMethod) && !"GOOGLE".equals(authMethod)) {
            throw new IllegalArgumentException("Unsupported session authentication method");
        }
        AuthSessionIssuance issuance = issuances.lockOpen(issuanceToken);
        if (priorId != null) {
            // 새 세션 INSERT의 사용자 FK 잠금을 앞당겨 정책 동의·Google 연결과 같은 순서를 지킨다.
            credentials.lockForSessionIssue(userId);
            AuthSession prior = lockSession(priorId);
            if (!active(prior, clock.instant())) {
                throw new ApiException(ApiErrorCode.AUTH_SESSION_CHANGED);
            }
            revoke(prior, databaseNow());
        }
        Instant now = databaseNow();
        byte[] cookie = OpaqueTokens.randomBytes(TOKEN_BYTES);
        AuthSession created = new AuthSession(userId, OpaqueTokens.hash(cookie), OpaqueTokens.randomBytes(CONTEXT_BYTES),
                authMethod, now);
        entityManager.persist(created);
        issuance.finalizeIssuance(now, created.getAuthSessionId());
        return grant(created, OpaqueTokens.encode(cookie), now);
    }

    /** 세션을 만들지 않는 정상 결과를 같은 발급 시도의 재사용 없이 종료한다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void finishWithoutSession(String issuanceToken) {
        issuances.lockOpen(issuanceToken).finalizeIssuance(databaseNow(), null);
    }

    /** 유효한 브라우저 쿠키로 같은 세션의 새 액세스 토큰을 발급한다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public SessionGrant restore(String cookie, String expectedContext) {
        byte[] context = expectedContext == null ? null : requireContext(expectedContext);
        AuthSession session = findByCookie(cookie, LockModeType.PESSIMISTIC_WRITE);
        Instant now = clock.instant();
        if (!active(session, now)) {
            throw new ApiException(ApiErrorCode.UNAUTHORIZED_SESSION);
        }
        requireMatchingContext(session, context);
        return grant(session, null, now.truncatedTo(ChronoUnit.SECONDS));
    }

    /** 현재 쿠키와 시작한 탭의 세션 구분값이 일치할 때만 로그아웃한다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void logout(String cookie, String expectedContext) {
        byte[] context = requireContext(expectedContext);
        AuthSession session = findByCookie(cookie, LockModeType.PESSIMISTIC_WRITE);
        if (active(session, clock.instant())) {
            requireMatchingContext(session, context);
            revoke(session, databaseNow());
        }
    }

    /** 브라우저 쿠키와 Bearer 토큰을 함께 요구하는 인증 경로에서 동일 세션인지 확인한다. */
    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public void requireMatchingCookie(String cookie, YmsPrincipal principal) {
        AuthSession session = findByCookie(cookie, LockModeType.NONE);
        if (!active(session, clock.instant()) || session.getAuthSessionId() != principal.sessionId()) {
            throw new ApiException(ApiErrorCode.UNAUTHORIZED_SESSION);
        }
    }

    /** 요청 트랜잭션에서 Bearer 토큰과 쿠키를 같은 세션 잠금으로 다시 확인한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireMatchingCookieForWrite(String cookie, YmsPrincipal principal) {
        byte[] rawCookie = OpaqueTokens.decodeOrNull(cookie, TOKEN_BYTES);
        if (rawCookie == null) {
            throw new ApiException(ApiErrorCode.UNAUTHORIZED_SESSION);
        }
        AuthSession session = lockSession(principal.sessionId());
        AuthAccessToken token = entityManager.find(AuthAccessToken.class, principal.accessTokenId());
        if (session == null || session.getUserId() != principal.userId() || !activeToken(token, session, clock.instant())
                || !MessageDigest.isEqual(OpaqueTokens.hash(rawCookie), session.getSessionTokenHash())) {
            throw new ApiException(ApiErrorCode.UNAUTHORIZED_SESSION);
        }
    }

    /** Authorization 값에서 인증된 사용자와 세션을 찾고, 무효한 값은 401로 거부한다. */
    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public YmsPrincipal authenticateBearer(String authorization) {
        if (authorization == null || !authorization.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
            throw new ApiException(ApiErrorCode.UNAUTHORIZED_SESSION);
        }
        byte[] raw = OpaqueTokens.decodeOrNull(authorization.substring(BEARER.length()), TOKEN_BYTES);
        if (raw == null) {
            throw new ApiException(ApiErrorCode.UNAUTHORIZED_SESSION);
        }
        Object[] pair = entityManager.createQuery("""
                select t, s from AuthAccessToken t, AuthSession s
                where t.authSessionId = s.authSessionId and t.tokenHash = :hash
                """, Object[].class).setParameter("hash", OpaqueTokens.hash(raw))
                .getResultList().stream().findFirst().orElseThrow(() -> new ApiException(ApiErrorCode.UNAUTHORIZED_SESSION));
        AuthAccessToken token = (AuthAccessToken) pair[0];
        AuthSession session = (AuthSession) pair[1];
        if (!activeToken(token, session, clock.instant())) {
            throw new ApiException(ApiErrorCode.UNAUTHORIZED_SESSION);
        }
        return new YmsPrincipal(session.getUserId(), session.getAuthSessionId(), token.getAuthAccessTokenId());
    }

    /** 연결에 고정한 인증 상태를 저장소 기준으로 다시 확인한다. */
    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public boolean isCurrent(YmsPrincipal principal) {
        AuthAccessToken token = entityManager.find(AuthAccessToken.class, principal.accessTokenId());
        AuthSession session = entityManager.find(AuthSession.class, principal.sessionId());
        return session != null && session.getUserId() == principal.userId() && activeToken(token, session, clock.instant());
    }

    /** 완료한 REST 요청 또는 승인한 STOMP 전송만 세션의 활동 시간을 갱신한다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void recordActivity(YmsPrincipal principal) {
        AuthSession session = lockSession(principal.sessionId());
        AuthAccessToken token = entityManager.find(AuthAccessToken.class, principal.accessTokenId());
        Instant now = clock.instant();
        if (session != null && session.getUserId() == principal.userId() && activeToken(token, session, now)) {
            Instant rounded = now.truncatedTo(ChronoUnit.SECONDS);
            if (rounded.isAfter(session.getLastActivityAt())) {
                session.recordActivity(rounded);
            }
        }
    }

    private AuthSession lockSession(long sessionId) {
        AuthSession session = entityManager.find(AuthSession.class, sessionId, LockModeType.PESSIMISTIC_WRITE);
        if (session != null) {
            // 현재 트랜잭션의 영속성 컨텍스트가 이미 가진 값도 잠금 뒤 다시 읽는다.
            entityManager.refresh(session, LockModeType.PESSIMISTIC_WRITE);
        }
        return session;
    }

    private Long observeActiveSessionId(String cookie) {
        byte[] raw = OpaqueTokens.decodeOrNull(cookie, TOKEN_BYTES);
        if (raw == null) {
            return null;
        }
        Instant now = clock.instant();
        return entityManager.createQuery("""
                select s.authSessionId from AuthSession s
                where s.sessionTokenHash = :hash and s.revokedAt is null
                and s.createdAt > :absoluteCutoff and s.lastActivityAt > :idleCutoff
                """, Long.class).setParameter("hash", OpaqueTokens.hash(raw))
                .setParameter("absoluteCutoff", now.minus(SESSION_LIFETIME))
                .setParameter("idleCutoff", now.minus(IDLE_LIFETIME))
                .getResultList().stream().findFirst().orElse(null);
    }

    private AuthSession findByCookie(String cookie, LockModeType lock) {
        byte[] raw = OpaqueTokens.decodeOrNull(cookie, TOKEN_BYTES);
        if (raw == null) {
            return null;
        }
        return entityManager.createQuery("select s from AuthSession s where s.sessionTokenHash = :hash", AuthSession.class)
                .setParameter("hash", OpaqueTokens.hash(raw))
                .setLockMode(lock)
                .getResultList().stream().findFirst().orElse(null);
    }

    private SessionGrant grant(AuthSession session, String cookie, Instant now) {
        byte[] accessToken = OpaqueTokens.randomBytes(TOKEN_BYTES);
        Instant absolute = session.getCreatedAt().plus(SESSION_LIFETIME);
        Instant expires = now.plus(ACCESS_LIFETIME);
        if (absolute.isBefore(expires)) {
            expires = absolute;
        }
        entityManager.persist(new AuthAccessToken(session.getAuthSessionId(), OpaqueTokens.hash(accessToken), expires));
        return new SessionGrant(session.getUserId(), OpaqueTokens.encode(session.getSessionContext()),
                OpaqueTokens.encode(accessToken), expires, cookie);
    }

    private void revoke(AuthSession session, Instant now) {
        session.revoke(now);
        events.publishEvent(new SessionRevoked(session.getAuthSessionId()));
    }

    private Instant databaseNow() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }

    private static boolean activeToken(AuthAccessToken token, AuthSession session, Instant now) {
        return token != null && active(session, now) && token.getAuthSessionId().equals(session.getAuthSessionId())
                && now.isBefore(token.getExpiresAt());
    }

    private static boolean active(AuthSession session, Instant now) {
        return session != null && session.getRevokedAt() == null
                && now.isBefore(session.getCreatedAt().plus(SESSION_LIFETIME))
                && now.isBefore(session.getLastActivityAt().plus(IDLE_LIFETIME));
    }

    private boolean activeEmailSession(AuthSession session, long userId) {
        return active(session, clock.instant()) && session.getUserId() == userId
                && "EMAIL_PASSWORD".equals(session.getAuthMethod());
    }

    private static byte[] requireContext(String context) {
        byte[] raw = OpaqueTokens.decodeOrNull(context, CONTEXT_BYTES);
        if (raw == null) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        return raw;
    }

    private static void requireMatchingContext(AuthSession session, byte[] expectedContext) {
        if (expectedContext != null && !MessageDigest.isEqual(session.getSessionContext(), expectedContext)) {
            throw new ApiException(ApiErrorCode.AUTH_SESSION_CHANGED);
        }
    }

    /** 자격 검증 전에 조회한 활성 세션의 교체 조건을 보관한다. */
    public static final class ReplacementContext {
        private final Long sessionId;

        private ReplacementContext(Long sessionId) {
            this.sessionId = sessionId;
        }
    }
}
