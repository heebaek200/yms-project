package com.yms._core.realtime;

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
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class StompProtocolTest {
    private static final String TAB = "tab-one";
    private static final String CONTROL_ID = "739d06bc-46aa-4018-92e5-d071167aadfe";
    private static final String CHAT_ID = "7d3569ea-af02-4546-b9b1-ada07183b468";
    private static final String CONTROL = "/user/queue/subscription-status";
    private static final String TOPIC = "/topic/projects/501";
    private static final YmsPrincipal MEMBER = new YmsPrincipal(101, 1, 2);

    private final SessionService sessions = mock(SessionService.class);
    private final PolicyConsentService consent = mock(PolicyConsentService.class);
    private final ResourceAccessGuard access = mock(ResourceAccessGuard.class);
    private final StompReplies replies = mock(StompReplies.class);
    private final MessageChannel channel = mock(MessageChannel.class);
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final StompClientSessions clients = new StompClientSessions(sessions, consent);
    private final YmsSubscriptionRegistry registry = new YmsSubscriptionRegistry(clients, replies);
    private final StompInboundGuard inbound = new StompInboundGuard(sessions, clients, access, replies, mapper);

    @BeforeEach
    void attachSocket() throws Exception {
        WebSocketSession socket = mock(WebSocketSession.class);
        when(socket.getId()).thenReturn(TAB);
        clients.decorate(mock(WebSocketHandler.class)).afterConnectionEstablished(socket);
        when(sessions.authenticateBearer("Bearer valid-test-value")).thenReturn(MEMBER);
        when(sessions.isCurrent(MEMBER)).thenReturn(true);
    }

    @Test
    void sendsReadyOnlyAfterBrokerRegistersControlSubscription() {
        connect();
        Message<byte[]> control = subscribe(CONTROL_ID, CONTROL);
        assertThat(inbound.preSend(control, channel)).isSameAs(control);
        verifyNoInteractions(replies);

        // Spring rewrites the user destination before it calls the simple broker.
        StompHeaderAccessor brokerHeaders = StompHeaderAccessor.wrap(control);
        brokerHeaders.setDestination("/queue/subscription-status-user" + TAB);
        registry.registerSubscription(MessageBuilder.createMessage(control.getPayload(), brokerHeaders.getMessageHeaders()));

        verify(replies).sendSubscriptionStatus(TAB, CONTROL_ID, CONTROL, null);
        assertThat(clients.client(TAB).controlId).isEqualTo(CONTROL_ID);
    }

    @Test
    void rejectsCurrentPolicyBeforeForwardingConnectAndSerializesTheContractError() {
        doThrow(new ApiException(ApiErrorCode.POLICY_CONSENT_REQUIRED)).when(consent).requireCurrent(MEMBER.userId());
        Message<byte[]> connect = connectMessage();
        assertThat(inbound.preSend(connect, channel)).isNull();
        assertThat(StompHeaderAccessor.wrap(connect).getNativeHeader("Authorization")).isNull();
        verify(replies).rejectConnection(TAB, ApiErrorCode.POLICY_CONSENT_REQUIRED);
        Message<byte[]> error = new YmsStompErrorHandler(mapper).errorFrame(TAB, ApiErrorCode.POLICY_CONSENT_REQUIRED);
        assertThat(StompHeaderAccessor.wrap(error).getCommand()).isEqualTo(StompCommand.ERROR);
        assertThat(mapper.readTree(error.getPayload()).path("errorCode").stringValue())
                .isEqualTo("POLICY_CONSENT_REQUIRED");
    }

    @Test
    void refusesAnUnauthorizedSubscriptionAndDropsDeliveryWhenMembershipChanges() {
        connect();
        Message<byte[]> control = subscribe(CONTROL_ID, CONTROL);
        inbound.preSend(control, channel);
        registry.registerSubscription(control);

        when(access.requireChatParticipation(MEMBER.userId(), 501)).thenThrow(
                new ApiException(ApiErrorCode.FORBIDDEN_CHAT_ACCESS)).thenReturn(201L).thenThrow(
                new ApiException(ApiErrorCode.FORBIDDEN_CHAT_ACCESS));
        Message<byte[]> topic = subscribe(CHAT_ID, TOPIC);
        assertThat(inbound.preSend(topic, channel)).isNull();
        verify(replies).sendSubscriptionStatus(TAB, CHAT_ID, TOPIC, ApiErrorCode.FORBIDDEN_CHAT_ACCESS);
        assertThat(inbound.preSend(topic, channel)).isSameAs(topic);
        registry.registerSubscription(topic);

        StompOutboundGuard outbound = new StompOutboundGuard(clients, access, registry, mapper);
        SimpMessageHeaderAccessor delivery = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        delivery.setSessionId(TAB);
        delivery.setSubscriptionId(CHAT_ID);
        delivery.setDestination(TOPIC);
        Message<byte[]> event = MessageBuilder.createMessage(new byte[0], delivery.getMessageHeaders());
        assertThat(outbound.beforeHandle(event, channel, mock(MessageHandler.class))).isNull();
        assertThat(clients.client(TAB).subscriptions).doesNotContainKey(CHAT_ID);
    }

    @Test
    void roomUpdatesRecheckParticipationAndAllowOnlyIdentifiersForFormerMembers() {
        connect();
        Message<byte[]> control = subscribe(CONTROL_ID, CONTROL);
        inbound.preSend(control, channel);
        registry.registerSubscription(control);

        String destination = "/user/queue/chat-room-updates";
        StompHeaderAccessor subscription = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        subscription.setSubscriptionId(CHAT_ID);
        subscription.setDestination(destination);
        subscription.setNativeHeader("workspaceId", "201");
        Message<byte[]> acceptedSubscription = message(subscription);
        assertThat(inbound.preSend(acceptedSubscription, channel)).isSameAs(acceptedSubscription);
        registry.registerSubscription(acceptedSubscription);

        StompOutboundGuard outbound = new StompOutboundGuard(clients, access, registry, mapper);
        MessageHandler socket = mock(MessageHandler.class);
        Message<byte[]> update = roomEvent("ROOM_UPDATED", true);
        Message<byte[]> stateChange = roomEvent("ROOM_STATE_CHANGED", false);
        Message<byte[]> privateRemoval = roomEvent("ROOM_REMOVED", true);
        Message<byte[]> removal = roomEvent("ROOM_REMOVED", false);
        when(access.requireChatParticipation(MEMBER.userId(), 501)).thenReturn(201L).thenThrow(
                new ApiException(ApiErrorCode.FORBIDDEN_CHAT_ACCESS));
        when(access.participatedInChat(MEMBER.userId(), 201, 501)).thenReturn(true);

        assertThat(outbound.beforeHandle(update, channel, socket)).isSameAs(update);
        assertThat(outbound.beforeHandle(stateChange, channel, socket)).isNull();
        assertThat(outbound.beforeHandle(update, channel, socket)).isNull();
        assertThat(outbound.beforeHandle(privateRemoval, channel, socket)).isNull();
        assertThat(outbound.beforeHandle(removal, channel, socket)).isSameAs(removal);
        assertThat(clients.client(TAB).subscriptions).containsKey(CHAT_ID);
    }

    private Message<byte[]> roomEvent(String type, boolean includeRoom) {
        SimpMessageHeaderAccessor delivery = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        delivery.setSessionId(TAB);
        delivery.setSubscriptionId(CHAT_ID);
        delivery.setDestination("/queue/chat-room-updates-user" + TAB);
        byte[] payload = mapper.writeValueAsBytes(includeRoom
                ? java.util.Map.of("type", type, "workspaceId", 201, "projectId", 501, "room", java.util.Map.of())
                : java.util.Map.of("type", type, "workspaceId", 201, "projectId", 501));
        return MessageBuilder.createMessage(payload, delivery.getMessageHeaders());
    }

    private void connect() {
        inbound.preSend(connectMessage(), channel);
    }

    private static Message<byte[]> connectMessage() {
        StompHeaderAccessor headers = StompHeaderAccessor.create(StompCommand.CONNECT);
        headers.setNativeHeader("Authorization", "Bearer valid-test-value");
        return message(headers);
    }

    private static Message<byte[]> subscribe(String id, String destination) {
        StompHeaderAccessor headers = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        headers.setSubscriptionId(id);
        headers.setDestination(destination);
        headers.setNativeHeader("ack", "auto");
        return message(headers);
    }

    private static Message<byte[]> message(StompHeaderAccessor headers) {
        headers.setSessionId(TAB);
        headers.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders());
    }
}
