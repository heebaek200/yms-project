package com.yms.chat.repository;

import com.yms.chat.entity.ChatMessage;
import org.springframework.data.jpa.repository.JpaRepository;

/** 프로젝트 채팅 메시지의 기본 저장과 조회를 제공합니다. */
public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {
}
