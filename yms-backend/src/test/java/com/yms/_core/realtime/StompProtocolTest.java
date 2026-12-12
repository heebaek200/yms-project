package com.yms._core.realtime;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.security.PolicyConsentService;
import com.yms._core.security.ResourceAccessGuard;
import com.yms._core.security.YmsPrincipal;
import com.yms.auth.service.SessionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.simp.user.DefaultUserDestinationResolver;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.messaging.simp.user.UserDestinationResult;
import org.springframework.messaging.support.ExecutorSubscribableChannel;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.messaging.DefaultSimpUserRegistry;
import org.springframework.web.socket.messaging.SessionConnectedEvent;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class StompProtocolTest {
    private static final String TAB = "tab-one";
    private static final String OTHER_TAB = "tab-two";
    private static final String CONTROL_ID = "739d06bc-46aa-4018-92e5-d071167aadfe";
    private static final String CHAT_ID = "7d3569ea-af02-4546-b9b1-ada07183b468";
    private static final String NEXT_CHAT_ID = "8471167b-aa8c-4576-9d69-3733c648d83c";
    private static final String NOTIFICATION_ID = "dcf5815d-7d1f-44f8-b596-9fe0d75c84d4";
    private static final String CONTROL = "/user/queue/subscription-status";
    private static final String TOPIC = "/topic/projects/501";
    private static final String OTHER_TOPIC = "/topic/projects/502";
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
    private final StompOutboundGuard outbound = new StompOutboundGuard(clients, access, registry, mapper);
    private final MessageHandler socketHandler = mock(MessageHandler.class);
    private final DefaultSimpUserRegistry userRegistry = new DefaultSimpUserRegistry();
    private final DefaultUserDestinationResolver destinations = new DefaultUserDestinationResolver(userRegistry);

    @BeforeEach
    void attachSocket() throws Exception {
        attach(TAB);
        when(sessions.authenticateBearer("Bearer valid-test-value")).thenReturn(MEMBER);
        when(sessions.isCurrent(MEMBER)).thenReturn(true);
    }

    @Test
    void sendsReadyOnlyAfterBrokerRegistersControlSubscription() {
        connect();
        Message<byte[]> control = subscribe(CONTROL_ID, CONTROL);
        assertThat(inbound.preSend(control, channel)).isSameAs(control);
        verifyNoInteractions(replies);

        register(control);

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
    void forwardsTheImmutableBrokerDisconnectAndStillStripsClientMetadata() {
        StompHeaderAccessor generated = StompHeaderAccessor.create(StompCommand.DISCONNECT);
        generated.setSessionId(TAB);
        Message<byte[]> disconnect = MessageBuilder.createMessage(new byte[0], generated.getMessageHeaders());
        assertThat(generated.isMutable()).isFalse();
        assertThat(inbound.preSend(disconnect, channel)).isSameAs(disconnect);

        StompHeaderAccessor fromClient = StompHeaderAccessor.create(StompCommand.DISCONNECT);
        fromClient.setNativeHeader("Authorization", "Bearer test-value");
        fromClient.setNativeHeader(SimpMessageHeaderAccessor.ORIGINAL_DESTINATION, CONTROL);
        Message<byte[]> clientDisconnect = message(fromClient);
        assertThat(inbound.preSend(clientDisconnect, channel)).isSameAs(clientDisconnect);
        assertThat(fromClient.getNativeHeader("Authorization")).isNull();
        assertThat(fromClient.getNativeHeader(SimpMessageHeaderAccessor.ORIGINAL_DESTINATION)).isNull();
    }

    @Test
    void refusesAnUnauthorizedSubscriptionAndDropsDeliveryWhenMembershipChanges() {
        connect();
        Message<byte[]> control = subscribe(CONTROL_ID, CONTROL);
        inbound.preSend(control, channel);
        register(control);

        when(access.requireChatParticipation(MEMBER.userId(), 501)).thenThrow(
                new ApiException(ApiErrorCode.FORBIDDEN_CHAT_ACCESS)).thenReturn(201L).thenThrow(
                new ApiException(ApiErrorCode.FORBIDDEN_CHAT_ACCESS));
        Message<byte[]> topic = subscribe(CHAT_ID, TOPIC);
        assertThat(inbound.preSend(topic, channel)).isNull();
        verify(replies).sendSubscriptionStatus(TAB, CHAT_ID, TOPIC, ApiErrorCode.FORBIDDEN_CHAT_ACCESS);
        Message<byte[]> renewed = subscribe(NEXT_CHAT_ID, TOPIC);
        assertThat(inbound.preSend(renewed, channel)).isSameAs(renewed);
        register(renewed);

        Message<byte[]> event = event(TAB, NEXT_CHAT_ID, TOPIC, null, new byte[0]);
        assertThat(outbound.beforeHandle(event, channel, socketHandler)).isNull();
        assertThat(clients.client(TAB).subscriptions).doesNotContainKey(NEXT_CHAT_ID);
    }

    @Test
    void roomUpdatesRecheckParticipationAndAllowOnlyIdentifiersForFormerMembers() {
        connect();
        Message<byte[]> control = subscribe(CONTROL_ID, CONTROL);
        inbound.preSend(control, channel);
        register(control);

        String destination = StompInboundGuard.CHAT_ROOM_UPDATES;
        StompHeaderAccessor subscription = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        subscription.setSubscriptionId(CHAT_ID);
        subscription.setDestination(destination);
        subscription.setNativeHeader("workspaceId", "201");
        Message<byte[]> acceptedSubscription = message(subscription);
        assertThat(inbound.preSend(acceptedSubscription, channel)).isSameAs(acceptedSubscription);
        register(acceptedSubscription);

        Message<byte[]> update = roomEvent("ROOM_UPDATED", true);
        Message<byte[]> stateChange = roomEvent("ROOM_STATE_CHANGED", false);
        Message<byte[]> privateRemoval = roomEvent("ROOM_REMOVED", true);
        Message<byte[]> removal = roomEvent("ROOM_REMOVED", false);
        when(access.requireChatParticipation(MEMBER.userId(), 501)).thenReturn(201L).thenThrow(
                new ApiException(ApiErrorCode.FORBIDDEN_CHAT_ACCESS));
        when(access.participatedInChat(MEMBER.userId(), 201, 501)).thenReturn(true);

        assertThat(outbound.beforeHandle(update, channel, socketHandler)).isSameAs(update);
        assertThat(outbound.beforeHandle(stateChange, channel, socketHandler)).isNull();
        assertThat(outbound.beforeHandle(update, channel, socketHandler)).isNull();
        assertThat(outbound.beforeHandle(privateRemoval, channel, socketHandler)).isNull();
        assertThat(outbound.beforeHandle(removal, channel, socketHandler)).isSameAs(removal);
        assertThat(clients.client(TAB).subscriptions).containsKey(CHAT_ID);
    }

    @Test
    void dropsQueuedFramesForUnsubscribedIdsAndChecksTheRegisteredBrokerDestination() {
        connectWithControl(TAB);
        when(access.requireChatParticipation(MEMBER.userId(), 501)).thenReturn(201L);
        when(access.requireChatParticipation(MEMBER.userId(), 502)).thenReturn(201L);
        Message<byte[]> original = subscribe(CHAT_ID, TOPIC);
        register(inbound.preSend(original, channel));
        Message<byte[]> queued = event(TAB, CHAT_ID, TOPIC, null, new byte[0]);

        StompHeaderAccessor unsubscribe = StompHeaderAccessor.create(StompCommand.UNSUBSCRIBE);
        unsubscribe.setSubscriptionId(CHAT_ID);
        registry.unregisterSubscription(inbound.preSend(message(unsubscribe), channel));
        assertThat(inbound.preSend(subscribe(CHAT_ID, OTHER_TOPIC), channel)).isNull();
        verify(replies).sendSubscriptionStatus(TAB, CHAT_ID, OTHER_TOPIC, ApiErrorCode.INVALID_INPUT_VALUE);

        Message<byte[]> replacement = subscribe(NEXT_CHAT_ID, OTHER_TOPIC);
        register(inbound.preSend(replacement, channel));
        assertThat(outbound.beforeHandle(queued, channel, socketHandler)).isNull();
        Message<byte[]> wrongDestination = event(TAB, NEXT_CHAT_ID, TOPIC, null, new byte[0]);
        assertThat(outbound.beforeHandle(wrongDestination, channel, socketHandler)).isNull();
        Message<byte[]> current = event(TAB, NEXT_CHAT_ID, OTHER_TOPIC, null, new byte[0]);
        assertThat(outbound.beforeHandle(current, channel, socketHandler)).isSameAs(current);
    }

    @Test
    void roleLossInvalidatesTheOldTopicEvenWhenParticipationReturnsBeforeDelivery() {
        connectWithControl(TAB);
        when(access.requireChatParticipation(MEMBER.userId(), 501)).thenReturn(201L);
        Message<byte[]> existing = subscribe(CHAT_ID, TOPIC);
        register(inbound.preSend(existing, channel));
        Message<byte[]> queued = event(TAB, CHAT_ID, TOPIC, null, new byte[0]);

        registry.onChatAccessLost(ChatAccessLost.projectParticipation(103, 501));
        assertThat(outbound.beforeHandle(queued, channel, socketHandler)).isSameAs(queued);
        registry.onChatAccessLost(ChatAccessLost.workspaceAccess(MEMBER.userId(), 201));
        assertThat(outbound.beforeHandle(queued, channel, socketHandler)).isNull();
        assertThat(clients.client(TAB).subscriptions).containsKey(CONTROL_ID).doesNotContainKey(CHAT_ID);

        Message<byte[]> newlyAuthorized = subscribe(NEXT_CHAT_ID, TOPIC);
        register(inbound.preSend(newlyAuthorized, channel));
        Message<byte[]> current = event(TAB, NEXT_CHAT_ID, TOPIC, null, new byte[0]);
        assertThat(outbound.beforeHandle(current, channel, socketHandler)).isSameAs(current);
        registry.onChatAccessLost(ChatAccessLost.projectDeleted(501));
        assertThat(outbound.beforeHandle(current, channel, socketHandler)).isNull();
    }

    @Test
    void subscriptionAcknowledgementResolvesOnlyToItsOwnTabForTheSameUser() throws Exception {
        attach(OTHER_TAB);
        connectWithControl(TAB);
        connectWithControl(OTHER_TAB);
        assertThat(userRegistry.getUser(MEMBER.getName()).getSessions()).hasSize(2);

        List<Message<?>> output = new ArrayList<>();
        ExecutorSubscribableChannel brokerChannel = new ExecutorSubscribableChannel();
        brokerChannel.subscribe(output::add);
        StaticListableBeanFactory beans = new StaticListableBeanFactory(Map.of(
                "template", new SimpMessagingTemplate(brokerChannel), "users", userRegistry));
        StompReplies routing = new StompReplies(beans.getBeanProvider(SimpMessagingTemplate.class),
                beans.getBeanProvider(MessageChannel.class), beans.getBeanProvider(SimpUserRegistry.class),
                new YmsStompErrorHandler(mapper), mapper);
        routing.sendSubscriptionStatus(TAB, NOTIFICATION_ID, "/user/queue/notifications", null);

        assertThat(output).hasSize(1);
        UserDestinationResult result = destinations.resolveDestination(output.getFirst());
        assertThat(result.getSessionIds()).containsExactly(TAB);
        assertThat(result.getTargetDestinations()).containsExactly(clients.client(TAB).subscriptions.get(CONTROL_ID)
                .brokerDestination());
        assertThat(result.getTargetDestinations()).doesNotContain(clients.client(OTHER_TAB).subscriptions.get(CONTROL_ID)
                .brokerDestination());
        String target = result.getTargetDestinations().iterator().next();
        Message<byte[]> wrongOrigin = event(TAB, CONTROL_ID, target, "/user/queue/notifications", new byte[0]);
        assertThat(outbound.beforeHandle(wrongOrigin, channel, socketHandler)).isNull();
        Message<byte[]> controlReply = event(TAB, CONTROL_ID, target, CONTROL, new byte[0]);
        assertThat(outbound.beforeHandle(controlReply, channel, socketHandler)).isSameAs(controlReply);
    }

    @Test
    void sendAdmissionDoesNotRecordActivityBeforeTheApplicationAcceptsTheMessage() {
        connectWithControl(TAB);
        when(access.requireChatParticipation(MEMBER.userId(), 501)).thenReturn(201L);
        StompHeaderAccessor send = StompHeaderAccessor.create(StompCommand.SEND);
        send.setDestination("/app/projects/501/messages");
        send.setSessionId(TAB);
        send.setLeaveMutable(true);
        Message<byte[]> invalidPayload = MessageBuilder.createMessage(mapper.writeValueAsBytes(Map.of(
                "clientMessageId", CHAT_ID)), send.getMessageHeaders());

        assertThat(inbound.preSend(invalidPayload, channel)).isSameAs(invalidPayload);
        verify(sessions, never()).recordActivity(MEMBER);
        clients.recordAcceptedSend(MEMBER);
        verify(sessions).recordActivity(MEMBER);
    }

    private void attach(String sessionId) throws Exception {
        WebSocketSession socket = mock(WebSocketSession.class);
        when(socket.getId()).thenReturn(sessionId);
        clients.decorate(mock(WebSocketHandler.class)).afterConnectionEstablished(socket);
    }

    private void connectWithControl(String sessionId) {
        StompHeaderAccessor connect = StompHeaderAccessor.create(StompCommand.CONNECT);
        connect.setNativeHeader("Authorization", "Bearer valid-test-value");
        inbound.preSend(message(connect, sessionId), channel);

        SimpMessageHeaderAccessor connected = SimpMessageHeaderAccessor.create(SimpMessageType.CONNECT_ACK);
        connected.setUser(MEMBER);
        connected.setSessionId(sessionId);
        userRegistry.onApplicationEvent(new SessionConnectedEvent(this,
                MessageBuilder.createMessage(new byte[0], connected.getMessageHeaders()), MEMBER));

        StompHeaderAccessor control = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        control.setSubscriptionId(CONTROL_ID);
        control.setDestination(CONTROL);
        register(inbound.preSend(message(control, sessionId), channel));
    }

    private void register(Message<?> message) {
        UserDestinationResult resolution = destinations.resolveDestination(message);
        if (resolution == null) {
            registry.registerSubscription(message);
            return;
        }
        StompHeaderAccessor broker = StompHeaderAccessor.wrap(message);
        broker.setDestination(resolution.getTargetDestinations().iterator().next());
        broker.setNativeHeader(SimpMessageHeaderAccessor.ORIGINAL_DESTINATION, resolution.getSubscribeDestination());
        registry.registerSubscription(MessageBuilder.createMessage(message.getPayload(), broker.getMessageHeaders()));
    }

    private Message<byte[]> roomEvent(String type, boolean includeRoom) {
        byte[] payload = mapper.writeValueAsBytes(includeRoom
                ? Map.of("type", type, "workspaceId", 201, "projectId", 501, "room", Map.of())
                : Map.of("type", type, "workspaceId", 201, "projectId", 501));
        return event(TAB, CHAT_ID, clients.client(TAB).subscriptions.get(CHAT_ID).brokerDestination(),
                StompInboundGuard.CHAT_ROOM_UPDATES, payload);
    }

    private static Message<byte[]> event(String sessionId, String subscriptionId, String target, String original,
            byte[] payload) {
        SimpMessageHeaderAccessor delivery = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        delivery.setSessionId(sessionId);
        delivery.setSubscriptionId(subscriptionId);
        delivery.setDestination(target);
        if (original != null) {
            delivery.setNativeHeader(SimpMessageHeaderAccessor.ORIGINAL_DESTINATION, original);
        }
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
        return message(headers, TAB);
    }

    private static Message<byte[]> message(StompHeaderAccessor headers, String sessionId) {
        headers.setSessionId(sessionId);
        headers.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders());
    }
}
