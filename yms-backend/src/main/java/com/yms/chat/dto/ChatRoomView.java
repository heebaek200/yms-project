package com.yms.chat.dto;

import java.time.Instant;

/** 방의 최신 메시지와 현재 참여자의 미읽음 상태를 같은 시점에서 나타냅니다. */
public record ChatRoomView(long projectId, String projectTitle, boolean archived, String lastMessage,
                           String lastSenderName, Long lastMessageId, Instant lastMessageAt, Long lastReadMessageId,
                           long unreadCount) {

    /** 읽음 갱신 응답에 필요한 두 커서와 해당 시점의 집계입니다. */
    public record ReadState(Long lastReadMessageId, Long lastMessageId, long unreadCount) {
    }
}
