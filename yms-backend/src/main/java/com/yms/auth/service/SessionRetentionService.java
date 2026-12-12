package com.yms.auth.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import jakarta.persistence.EntityManager;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 인증 세션과 발급 복구 기록의 만료분을 제한된 크기로 정리한다. */
@Service
public class SessionRetentionService {
    private static final int BATCH_SIZE = 500;
    private static final Duration ISSUED_ATTEMPT_RETENTION = Duration.ofHours(9);

    private final EntityManager entityManager;
    private final Clock clock;

    /** 정리 기준을 서비스 시계와 같은 UTC 시각으로 계산한다. */
    public SessionRetentionService(EntityManager entityManager, Clock clock) {
        this.entityManager = entityManager;
        this.clock = clock;
    }

    /** 만료된 토큰·발급 기록과 복구에 필요하지 않은 세션을 제거한다. */
    @Scheduled(initialDelay = 60_000, fixedDelay = 60_000)
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void purgeExpired() {
        Instant now = clock.instant();
        purgeAccessTokens(now);
        purgeIssuances(now, now.minus(ISSUED_ATTEMPT_RETENTION));
        purgeSessions(now.minus(SessionService.IDLE_LIFETIME), now.minus(SessionService.SESSION_LIFETIME));
    }

    private void purgeAccessTokens(Instant now) {
        List<Long> ids = entityManager.createQuery("""
                select t.authAccessTokenId from AuthAccessToken t where t.expiresAt <= :now
                order by t.expiresAt, t.authAccessTokenId
                """, Long.class).setParameter("now", now).setMaxResults(BATCH_SIZE).getResultList();
        if (!ids.isEmpty()) {
            entityManager.createQuery("delete from AuthAccessToken t where t.authAccessTokenId in :ids")
                    .setParameter("ids", ids).executeUpdate();
        }
    }

    private void purgeIssuances(Instant now, Instant issuedCutoff) {
        List<Long> ids = entityManager.createQuery("""
                select i.authSessionIssuanceId from AuthSessionIssuance i
                where (i.authSessionId is null and i.expiresAt <= :now)
                or (i.authSessionId is not null and i.createdAt <= :issuedCutoff)
                order by i.createdAt, i.authSessionIssuanceId
                """, Long.class).setParameter("now", now).setParameter("issuedCutoff", issuedCutoff)
                .setMaxResults(BATCH_SIZE).getResultList();
        if (!ids.isEmpty()) {
            // 만료 시간 직전에 승인된 발급이 후보 조회 후 세션과 연결될 수 있다.
            entityManager.createQuery("""
                    delete from AuthSessionIssuance i where i.authSessionIssuanceId in :ids
                    and ((i.authSessionId is null and i.expiresAt <= :now)
                    or (i.authSessionId is not null and i.createdAt <= :issuedCutoff))
                    """).setParameter("ids", ids).setParameter("now", now).setParameter("issuedCutoff", issuedCutoff)
                    .executeUpdate();
        }
    }

    private void purgeSessions(Instant idleCutoff, Instant absoluteCutoff) {
        List<Long> ids = entityManager.createQuery("""
                select s.authSessionId from AuthSession s
                where (s.revokedAt is not null or s.createdAt <= :absoluteCutoff or s.lastActivityAt <= :idleCutoff)
                and not exists (select i.authSessionIssuanceId from AuthSessionIssuance i
                                 where i.authSessionId = s.authSessionId)
                order by s.createdAt, s.authSessionId
                """, Long.class).setParameter("absoluteCutoff", absoluteCutoff).setParameter("idleCutoff", idleCutoff)
                .setMaxResults(BATCH_SIZE).getResultList();
        if (!ids.isEmpty()) {
            entityManager.createQuery("""
                    delete from AuthSession s where s.authSessionId in :ids
                    and (s.revokedAt is not null or s.createdAt <= :absoluteCutoff or s.lastActivityAt <= :idleCutoff)
                    """).setParameter("ids", ids).setParameter("absoluteCutoff", absoluteCutoff)
                    .setParameter("idleCutoff", idleCutoff).executeUpdate();
        }
    }
}
