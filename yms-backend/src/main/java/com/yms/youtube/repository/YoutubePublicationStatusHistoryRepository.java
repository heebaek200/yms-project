package com.yms.youtube.repository;

import com.yms.youtube.entity.YoutubePublicationStatusHistory;
import org.springframework.data.jpa.repository.JpaRepository;

/** YouTube 게시물의 생명주기 변경 이력의 기본 저장과 조회를 제공합니다. */
public interface YoutubePublicationStatusHistoryRepository extends JpaRepository<YoutubePublicationStatusHistory, Long> {
}
