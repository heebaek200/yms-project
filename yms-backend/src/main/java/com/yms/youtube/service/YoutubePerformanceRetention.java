package com.yms.youtube.service;

import java.time.Clock;
import java.time.Duration;

import jakarta.persistence.EntityManager;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 앱 시작과 매일 만료된 YouTube 원본 성과 값을 정리합니다. */
@Service
public class YoutubePerformanceRetention {
    private static final Duration CLEANUP_AGE = Duration.ofDays(29);
    private final EntityManager entities;
    private final Clock clock;

    /** 작업 시작 시 조회·갱신에 사용할 공통 시계를 받습니다. */
    public YoutubePerformanceRetention(EntityManager entities, Clock clock) {
        this.entities = entities;
        this.clock = clock;
    }

    /** 29일이 지난 값만 저장 시점 조건으로 다시 검사하여 비웁니다. */
    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(cron = "0 15 4 * * *", zone = "Asia/Seoul")
    @Transactional
    public void clearExpiredMetrics() {
        entities.createQuery("""
                UPDATE VideoPerformance p SET p.viewCount = NULL, p.likeCount = NULL
                     , p.commentCount = NULL, p.lastSuccessAt = NULL
                WHERE p.lastSuccessAt <= :cutoff
                """).setParameter("cutoff", clock.instant().minus(CLEANUP_AGE)).executeUpdate();
    }
}
