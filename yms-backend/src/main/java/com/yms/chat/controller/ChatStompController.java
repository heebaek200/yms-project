package com.yms.chat.controller;

import java.security.Principal;
import java.util.UUID;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.realtime.StompReplies;
import com.yms._core.security.YmsPrincipal;
import com.yms._core.validation.ApiInput;
import com.yms.chat.dto.ChatMessageView;
import com.yms.chat.service.ChatWriteService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.stereotype.Controller;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 발신 세션의 STOMP 메시지를 저장하고 같은 세션에 전송 결과를 보냅니다. */
@Controller
public class ChatStompController {
    private static final Logger LOG = LoggerFactory.getLogger(ChatStompController.class);
    private final JsonMapper json;
    private final ChatWriteService chat;
    private final StompReplies replies;

    /** JSON 검증 결과와 커밋된 저장 결과를 세션별 응답 전송기에 연결합니다. */
    public ChatStompController(JsonMapper json, ChatWriteService chat, StompReplies replies) {
        this.json = json;
        this.chat = chat;
        this.replies = replies;
    }

    /** 본문과 전송 UUID를 검증한 뒤 커밋된 메시지 또는 식별 가능한 오류를 반환합니다. */
    @MessageMapping("/projects/{projectId}/messages")
    public void send(@DestinationVariable("projectId") long projectId, @Payload byte[] payload, Principal principal,
            @Header(SimpMessageHeaderAccessor.SESSION_ID_HEADER) String sessionId) {
        String clientMessageId = null;
        ChatMessageView sent;
        try {
            if (!(principal instanceof YmsPrincipal authenticated)) {
                throw new ApiException(ApiErrorCode.UNAUTHORIZED_SESSION);
            }
            JsonNode body = json.readTree(payload);
            clientMessageId = clientId(body.get("clientMessageId"));
            String message = ApiInput.requiredText(body.get("message"), 2000);
            sent = chat.send(authenticated, projectId, clientMessageId, message);
        } catch (ApiException rejected) {
            replies.rejectChatSend(sessionId, projectId, clientMessageId, rejected.code());
            return;
        } catch (JacksonException invalid) {
            replies.rejectChatSend(sessionId, projectId, clientMessageId, ApiErrorCode.INVALID_INPUT_VALUE);
            return;
        } catch (RuntimeException failure) {
            LOG.error("채팅 메시지 저장을 완료하지 못했습니다.", failure);
            replies.rejectChatSend(sessionId, projectId, clientMessageId, ApiErrorCode.INTERNAL_SERVER_ERROR);
            return;
        }
        replies.sendToSession(sessionId, "/user/queue/chat-message-results",
                new Sent(projectId, clientMessageId, true, sent));
    }

    private static String clientId(JsonNode field) {
        if (field == null || !field.isString()) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        String input = field.stringValue();
        String normalized;
        try {
            normalized = UUID.fromString(input).toString();
        } catch (IllegalArgumentException invalid) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        if (!normalized.equalsIgnoreCase(input)) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        return normalized;
    }

    private record Sent(long projectId, String clientMessageId, boolean success, ChatMessageView data) {
    }
}
