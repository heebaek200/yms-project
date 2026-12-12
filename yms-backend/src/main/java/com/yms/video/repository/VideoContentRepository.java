package com.yms.video.repository;

import com.yms.video.entity.VideoContent;
import org.springframework.data.jpa.repository.JpaRepository;

/** 완성된 논리적 영상 결과물의 기본 저장과 조회를 제공합니다. */
public interface VideoContentRepository extends JpaRepository<VideoContent, Long> {
}
