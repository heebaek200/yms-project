package com.yms.chat.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.response.PageResponse;
import com.yms._core.security.ResourceAccessGuard;
import com.yms.chat.dto.ChatMessagePage;
import com.yms.chat.dto.ChatMessageView;
import com.yms.chat.dto.ChatRoomPage;
import com.yms.chat.dto.ChatRoomView;
import com.yms.chat.repository.ChatQueries;
import com.yms.chat.repository.ChatQueries.MessageRow;
import com.yms.chat.repository.ChatQueries.RoomSnapshot;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 현재 참여 중인 사용자의 채팅방과 메시지 범위를 조회합니다. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class ChatReadService {
    private final ResourceAccessGuard access;
    private final ChatQueries chat;

    /** 읽기 권한과 같은 스냅샷에서 사용할 채팅 조회를 결합합니다. */
    public ChatReadService(ResourceAccessGuard access, ChatQueries chat) {
        this.access = access;
        this.chat = chat;
    }

    /** 접근 가능한 방을 검색하고 초과된 페이지 번호를 보정합니다. */
    public ChatRoomPage rooms(long userId, long workspaceId, String keyword, long page, int size) {
        access.requireWorkspaceMembership(userId, workspaceId);
        String pattern = searchPattern(keyword);
        long count = chat.countRooms(userId, workspaceId, pattern);
        PageResponse.Window window = PageResponse.window(page, size, count, PageResponse.Numbering.ONE_BASED);
        List<ChatRoomView> rooms = chat.rooms(userId, workspaceId, pattern, window).stream()
                .map(RoomSnapshot::room).toList();
        return new ChatRoomPage(rooms, window.page(), size, count);
    }

    /** URL의 제작팀과 참여 권한에 맞는 동일 시점 요약을 반환합니다. */
    public ChatRoomView room(long userId, long workspaceId, long projectId) {
        return chat.room(workspaceId, projectId, userId).stream().findFirst().map(RoomSnapshot::room)
                .orElseThrow(() -> new ApiException(ApiErrorCode.FORBIDDEN_CHAT_ACCESS));
    }

    /** 방 안의 이전 메시지까지 연결한 오름차순 메시지 페이지를 반환합니다. */
    public ChatMessagePage messages(long userId, long projectId, Long beforeMessageId, int size) {
        access.requireChatParticipation(userId, projectId);
        List<MessageRow> rows = chat.messages(projectId, beforeMessageId, size + 1);
        int pageSize = Math.min(rows.size(), size);
        List<ChatMessageView> messages = new ArrayList<>(pageSize);
        for (int index = pageSize - 1; index >= 0; index--) {
            Long previous = index + 1 < rows.size() ? rows.get(index + 1).id() : null;
            messages.add(rows.get(index).view(previous));
        }
        boolean hasMore = rows.size() > size;
        Long nextBefore = hasMore ? rows.get(pageSize - 1).id() : null;
        return new ChatMessagePage(List.copyOf(messages), nextBefore, hasMore);
    }

    private static String searchPattern(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return null;
        }
        return "%" + keyword.trim().toLowerCase(Locale.ROOT).replace("!", "!!")
                .replace("%", "!%").replace("_", "!_") + "%";
    }
}
