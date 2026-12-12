package com.yms._core.realtime;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.security.PolicyConsentService;
import com.yms._core.security.ResourceAccessGuard;
import com.yms._core.security.YmsPrincipal;
import com.yms.auth.service.SessionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompDecoder;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class StompInboundBoundaryTest {
    private static final String CONNECTION = "test-connection";
    private static final String CONTROL_ID = "9209b8d5-2294-4e45-a7ce-7f8534aa0dee";
    private static final String DATA_ID = "d7d37ac4-85ab-4de8-b13e-54d6013767ca";
    private static final String MESSAGE_ID = "a70e2321-5751-4d59-955d-25d5acd100c5";
    private static final YmsPrincipal USER = new YmsPrincipal(103, 201, 305);

    private final SessionService sessions = mock(SessionService.class);
    private final StompReplies replies = mock(StompReplies.class);
    private final ResourceAccessGuard access = mock(ResourceAccessGuard.class);
    private final StompClientSessions clients = new StompClientSessions(sessions, mock(PolicyConsentService.class));
    private final StompInboundGuard guard = new StompInboundGuard(sessions, clients, access, replies,
            JsonMapper.builder().build());
    private final MessageChannel broker = mock(MessageChannel.class);

    @BeforeEach
    void attachSocket() throws Exception {
        WebSocketSession socket = mock(WebSocketSession.class);
        when(socket.getId()).thenReturn(CONNECTION);
        when(sessions.isCurrent(USER)).thenReturn(true);
        clients.decorate(mock(WebSocketHandler.class)).afterConnectionEstablished(socket);
    }

    @Test
    void rejectsDuplicateCredentialsAndStripsThemFromTheFrame() {
        String wire = "CONNECT\naccept-version:1.2\nAuthorization:Bearer first\nAuthorization:Bearer second\n\n\0";
        Message<byte[]> decoded = new StompDecoder().decode(ByteBuffer.wrap(wire.getBytes(StandardCharsets.UTF_8)))
                .getFirst();
        StompHeaderAccessor connection = MessageHeaderAccessor.getAccessor(decoded, StompHeaderAccessor.class);
        assertThat(connection).isNotNull();
        connection.setSessionId(CONNECTION);
        when(sessions.authenticateBearer(null)).thenThrow(new ApiException(ApiErrorCode.UNAUTHORIZED_SESSION));

        assertThat(guard.preSend(decoded, broker)).isNull();

        assertThat(connection.getNativeHeader("Authorization")).isNull();
        assertThat(clients.client(CONNECTION).principal()).isNull();
        verify(sessions).authenticateBearer(null);
        verify(replies).rejectConnection(CONNECTION, ApiErrorCode.UNAUTHORIZED_SESSION);
    }

    @Test
    void doesNotPermitDataSubscriptionWhileControlIsPendingBrokerRegistration() {
        clients.connect(CONNECTION, USER);
        Message<byte[]> control = frame(subscription(CONTROL_ID, StompReplies.CONTROL_DESTINATION), "");
        assertThat(guard.preSend(control, broker)).isSameAs(control);
        assertThat(clients.client(CONNECTION).controlId).isNull();

        Message<byte[]> topic = frame(subscription(DATA_ID, "/topic/projects/30"), "");
        assertThat(guard.preSend(topic, broker)).isNull();

        verify(replies).rejectConnection(CONNECTION, ApiErrorCode.INVALID_INPUT_VALUE);
        verifyNoInteractions(access);
    }

    @Test
    void rejectsAnAmbiguousWorkspaceHeaderWithoutQueryingMembership() {
        registerControl();
        StompHeaderAccessor data = subscription(DATA_ID, StompInboundGuard.CHAT_ROOM_UPDATES);
        data.addNativeHeader("workspaceId", "7");
        data.addNativeHeader("workspaceId", "8");

        assertThat(guard.preSend(frame(data, ""), broker)).isNull();

        verify(replies).sendSubscriptionStatus(CONNECTION, DATA_ID, StompInboundGuard.CHAT_ROOM_UPDATES,
                ApiErrorCode.INVALID_INPUT_VALUE);
        verifyNoInteractions(access);
    }

    @Test
    void refusesClientAcknowledgementModeOnAnOrdinarySubscription() {
        registerControl();
        StompHeaderAccessor data = subscription(DATA_ID, "/topic/projects/30");
        data.setNativeHeader("ack", "client-individual");

        assertThat(guard.preSend(frame(data, ""), broker)).isNull();
        assertThat(clients.client(CONNECTION).subscriptions).doesNotContainKey(DATA_ID);

        verify(replies).sendSubscriptionStatus(CONNECTION, DATA_ID, "/topic/projects/30",
                ApiErrorCode.INVALID_INPUT_VALUE);
        verifyNoInteractions(access);
    }

    @Test
    void rejectsAnOverflowingProjectIdBeforeCheckingParticipation() {
        clients.connect(CONNECTION, USER);
        StompHeaderAccessor send = StompHeaderAccessor.create(StompCommand.SEND);
        send.setDestination("/app/projects/9223372036854775808/messages");

        assertThat(guard.preSend(frame(send, "{\"clientMessageId\":\"" + MESSAGE_ID + "\"}"), broker)).isNull();

        verify(replies).rejectConnection(CONNECTION, ApiErrorCode.INVALID_INPUT_VALUE);
        verifyNoInteractions(access);
    }

    @Test
    void preservesTheCanonicalMessageIdWhenParticipationWasRevoked() {
        clients.connect(CONNECTION, USER);
        StompHeaderAccessor send = StompHeaderAccessor.create(StompCommand.SEND);
        send.setDestination("/app/projects/30/messages");
        when(access.requireChatParticipation(USER.userId(), 30))
                .thenThrow(new ApiException(ApiErrorCode.FORBIDDEN_CHAT_ACCESS));

        String json = "{\"clientMessageId\":\"" + MESSAGE_ID.toUpperCase(Locale.ROOT) + "\",\"message\":\"Hello\"}";
        assertThat(guard.preSend(frame(send, json), broker)).isNull();

        verify(replies).rejectChatSend(CONNECTION, 30, MESSAGE_ID, ApiErrorCode.FORBIDDEN_CHAT_ACCESS);
    }

    private void registerControl() {
        clients.connect(CONNECTION, USER);
        StompHeaderAccessor control = subscription(CONTROL_ID, StompReplies.CONTROL_DESTINATION);
        Message<byte[]> request = frame(control, "");
        assertThat(guard.preSend(request, broker)).isSameAs(request);
        StompHeaderAccessor resolved = subscription(CONTROL_ID, "/queue/subscription-status-user" + CONNECTION);
        resolved.setNativeHeader(SimpMessageHeaderAccessor.ORIGINAL_DESTINATION, StompReplies.CONTROL_DESTINATION);
        new YmsSubscriptionRegistry(clients, replies).registerSubscription(frame(resolved, ""));
        assertThat(clients.client(CONNECTION).controlId).isEqualTo(CONTROL_ID);
    }

    private static StompHeaderAccessor subscription(String id, String destination) {
        StompHeaderAccessor headers = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        headers.setSubscriptionId(id);
        headers.setDestination(destination);
        return headers;
    }

    private static Message<byte[]> frame(StompHeaderAccessor headers, String payload) {
        headers.setSessionId(CONNECTION);
        headers.setLeaveMutable(true);
        return MessageBuilder.createMessage(payload.getBytes(StandardCharsets.UTF_8), headers.getMessageHeaders());
    }
}
