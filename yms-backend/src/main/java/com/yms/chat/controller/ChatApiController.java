package com.yms.chat.controller;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.response.ApiResponse;
import com.yms._core.security.YmsPrincipal;
import com.yms.chat.dto.ChatMessagePage;
import com.yms.chat.dto.ChatRoomPage;
import com.yms.chat.dto.ChatRoomView;
import com.yms.chat.dto.ChatRoomView.ReadState;
import com.yms.chat.service.ChatReadService;
import com.yms.chat.service.ChatWriteService;
import jakarta.validation.constraints.Positive;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** STOMP 연결 시의 복구와 읽음 갱신에 쓰는 채팅 REST API입니다. */
@RestController
public class ChatApiController {
    private final ChatReadService reads;
    private final ChatWriteService writes;

    /** 같은 방 권한과 저장 규칙을 공유하는 조회 및 변경 서비스를 받습니다. */
    public ChatApiController(ChatReadService reads, ChatWriteService writes) {
        this.reads = reads;
        this.writes = writes;
    }

    /** 제작팀의 참여 방을 최신 활동과 요청한 검색 조건에 따라 조회합니다. */
    @GetMapping("/api/workspaces/{workspaceId}/chat-rooms")
    public ApiResponse<ChatRoomPage> rooms(@AuthenticationPrincipal YmsPrincipal principal,
            @Positive @PathVariable long workspaceId, @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String page, @RequestParam(required = false) String size) {
        long requestedPage = page == null ? 1 : positiveNumber(page);
        return ApiResponse.success(reads.rooms(principal.userId(), workspaceId, keyword, requestedPage,
                pageSize(size, 20)));
    }

    /** 제작팀을 변경하기 전에도 해당 제작팀에서 현재 열 수 있는 방을 확인합니다. */
    @GetMapping("/api/workspaces/{workspaceId}/chat-rooms/{projectId}")
    public ApiResponse<ChatRoomView> room(@AuthenticationPrincipal YmsPrincipal principal,
            @Positive @PathVariable long workspaceId, @Positive @PathVariable long projectId) {
        return ApiResponse.success(reads.room(principal.userId(), workspaceId, projectId));
    }

    /** 현재 참여한 프로젝트의 과거 메시지를 복구용 커서와 함께 조회합니다. */
    @GetMapping("/api/projects/{projectId}/messages")
    public ApiResponse<ChatMessagePage> messages(@AuthenticationPrincipal YmsPrincipal principal,
            @Positive @PathVariable long projectId, @RequestParam(required = false) String beforeMessageId,
            @RequestParam(required = false) String size) {
        Long before = beforeMessageId == null ? null : positiveNumber(beforeMessageId);
        return ApiResponse.success(reads.messages(principal.userId(), projectId, before, pageSize(size, 50)));
    }

    /** 현재 참여한 방의 마지막 읽음 위치와 같은 시점의 미읽음 수를 반환합니다. */
    @PatchMapping("/api/projects/{projectId}/messages/read")
    public ApiResponse<ReadState> markRead(@AuthenticationPrincipal YmsPrincipal principal,
            @Positive @PathVariable long projectId, @RequestBody JsonNode body) {
        JsonNode messageId = body.get("lastReadMessageId");
        if (messageId == null || !messageId.isIntegralNumber() || !messageId.canConvertToLong()
                || messageId.longValue() < 1) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        return ApiResponse.success(writes.markRead(principal.userId(), projectId, messageId.longValue()));
    }

    private static int pageSize(String text, int defaultSize) {
        long size = text == null ? defaultSize : positiveNumber(text);
        if (size > 100) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        return (int) size;
    }

    private static long positiveNumber(String text) {
        if (text.matches("[0-9]+")) {
            try {
                long number = Long.parseLong(text);
                if (number > 0) {
                    return number;
                }
            } catch (NumberFormatException outOfRange) {
                throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
            }
        }
        throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
    }
}
