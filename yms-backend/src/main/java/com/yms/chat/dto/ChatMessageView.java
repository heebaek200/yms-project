package com.yms.chat.dto;

import java.time.Instant;

/** 과거 조회, 발신 결과, 실시간 채팅 이벤트에서 공유하는 메시지입니다. */
public record ChatMessageView(long chatMessageId, Long previousMessageId, long projectId, String clientMessageId,
                              long senderProjectMemberId, long senderUserId, String senderName, String message,
                              Instant sentAt) {
}
