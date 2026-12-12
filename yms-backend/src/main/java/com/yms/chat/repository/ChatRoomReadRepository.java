package com.yms.chat.repository;

import com.yms.chat.entity.ChatRoomRead;
import org.springframework.data.jpa.repository.JpaRepository;

/** 참여자별 마지막 채팅 읽음 위치의 기본 저장과 조회를 제공합니다. */
public interface ChatRoomReadRepository extends JpaRepository<ChatRoomRead, Long> {
}
