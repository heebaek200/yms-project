package com.yms.video.repository;

import com.yms.video.entity.VideoContentPrimaryProjectHistory;
import org.springframework.data.jpa.repository.JpaRepository;

/** 영상 결과물의 대표 프로젝트 변경 이력의 기본 저장과 조회를 제공합니다. */
public interface VideoContentPrimaryProjectHistoryRepository extends JpaRepository<VideoContentPrimaryProjectHistory, Long> {
}
