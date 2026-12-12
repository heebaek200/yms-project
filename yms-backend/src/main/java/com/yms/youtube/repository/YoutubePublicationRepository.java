package com.yms.youtube.repository;

import com.yms.youtube.entity.YoutubePublication;
import org.springframework.data.jpa.repository.JpaRepository;

/** 영상 결과물의 개별 YouTube 게시물의 기본 저장과 조회를 제공합니다. */
public interface YoutubePublicationRepository extends JpaRepository<YoutubePublication, Long> {
}
