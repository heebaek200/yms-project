package com.yms.chat.controller;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.realtime.StompReplies;
import com.yms._core.security.YmsPrincipal;
import com.yms.chat.dto.ChatMessageView;
import com.yms.chat.service.ChatReadService;
import com.yms.chat.service.ChatWriteService;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ChatMessageBoundariesTest {
    private static final long PROJECT = 30L;
    private static final YmsPrincipal USER = new YmsPrincipal(101, 201, 301);
    private static final String SESSION = "chat-session";
    private static final String UUID = "d1dff913-eed9-45f6-9f72-540b3148137c";
    private static final String CHARACTER = "\uD83D\uDE03";

    private final JsonMapper json = JsonMapper.builder().build();
    private final ChatWriteService chat = mock(ChatWriteService.class);
    private final StompReplies replies = mock(StompReplies.class);
    private final ChatStompController stomp = new ChatStompController(json, chat, replies);

    @Test
    void countsSupplementaryCharactersAfterTrimmingAndAcknowledgesTheOriginalSession() {
        String body = CHARACTER.repeat(2000);
        when(chat.send(USER, PROJECT, UUID, body)).thenReturn(new ChatMessageView(41, null, PROJECT, UUID,
                207, USER.userId(), "Worker", body, Instant.parse("2026-12-12T07:00:00Z")));

        stomp.send(PROJECT, payload("   " + body + "  "), USER, SESSION);

        verify(chat).send(USER, PROJECT, UUID, body);
        verify(replies).sendToSession(eq(SESSION), eq("/user/queue/chat-message-results"), any());
    }

    @Test
    void rejectsMessagesOverTheCharacterLimitAndStillIdentifiesTheAttempt() {
        stomp.send(PROJECT, payload(CHARACTER.repeat(2001)), USER, SESSION);

        verifyNoInteractions(chat);
        verify(replies).rejectChatSend(SESSION, PROJECT, UUID, ApiErrorCode.INVALID_INPUT_VALUE);
    }

    @Test
    void refusesCoercedAndOverflowingReadPositionsBeforeMutatingTheRoom() {
        ChatApiController rest = new ChatApiController(mock(ChatReadService.class), chat);
        List<String> invalid = List.of("\"41\"", "41.0", "41e0", "9223372036854775808", "null");
        for (String input : invalid) {
            assertThatExceptionOfType(ApiException.class).isThrownBy(() -> rest.markRead(USER, PROJECT,
                    json.readTree("{\"lastReadMessageId\":" + input + "}")))
                    .satisfies(error -> assertThat(error.code()).isEqualTo(ApiErrorCode.INVALID_INPUT_VALUE));
        }

        verifyNoInteractions(chat);
    }

    private byte[] payload(String message) {
        return json.writeValueAsBytes(Map.of("clientMessageId", UUID.toUpperCase(Locale.ROOT), "message", message));
    }
}
