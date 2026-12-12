package com.yms.chat.dto;

import java.util.List;

/** 오름차순 메시지와 같은 방의 이전 페이지에 사용할 커서입니다. */
public record ChatMessagePage(List<ChatMessageView> messages, Long nextBeforeMessageId, boolean hasMore) {
}
