package com.yms.chat.dto;

import java.util.List;

/** 검색 조건에 맞는 채팅방과 실제로 적용한 페이지 정보입니다. */
public record ChatRoomPage(List<ChatRoomView> items, long page, int size, long totalCount) {
}
