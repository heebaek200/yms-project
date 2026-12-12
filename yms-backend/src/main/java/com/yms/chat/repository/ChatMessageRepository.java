package com.yms.chat.repository;

import java.util.Optional;

import com.yms.chat.entity.ChatMessage;
import org.springframework.data.jpa.repository.JpaRepository;

/** 프로젝트 채팅 메시지의 기본 저장과 조회를 제공합니다. */
public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {

    /** 이전 시도에서 같은 발신 참여자와 식별자로 저장한 메시지를 찾습니다. */
    Optional<ChatMessage> findBySenderProjectMemberIdAndClientMessageId(long senderProjectMemberId,
            String clientMessageId);

    /** 읽음 요청이 지목한 메시지가 방에 있는지 확인합니다. */
    boolean existsByChatMessageIdAndProjectId(long chatMessageId, long projectId);
}
