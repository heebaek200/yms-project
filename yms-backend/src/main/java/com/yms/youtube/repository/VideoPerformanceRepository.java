package com.yms.youtube.repository;

import com.yms.youtube.entity.VideoPerformance;
import org.springframework.data.jpa.repository.JpaRepository;

/** YouTube 게시물의 공개 지표와 동기화 결과의 기본 저장과 조회를 제공합니다. */
public interface VideoPerformanceRepository extends JpaRepository<VideoPerformance, Long> {
}
