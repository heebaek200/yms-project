package com.yms._core.realtime;

import com.yms._core.error.ApiException;
import com.yms._core.security.ResourceAccessGuard;
import com.yms._core.security.YmsPrincipal;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.support.ExecutorChannelInterceptor;
import org.springframework.messaging.support.NativeMessageHeaderAccessor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 이벤트가 웹소켓으로 전달되기 직전에 세션, 구독 및 테넌트 경계를 다시 검사한다. */
@Component
public class StompOutboundGuard implements ExecutorChannelInterceptor {
    private final StompClientSessions clients;
    private final ResourceAccessGuard access;
    private final YmsSubscriptionRegistry registry;
    private final JsonMapper mapper;

    /** 브로커 구독과 최신 프로젝트 접근 여부를 활용한다. */
    public StompOutboundGuard(StompClientSessions clients, ResourceAccessGuard access,
            YmsSubscriptionRegistry registry, JsonMapper mapper) {
        this.clients = clients;
        this.access = access;
        this.registry = registry;
        this.mapper = mapper;
    }

    /** 권한을 잃은 구독, 오래된 세션 또는 다른 제작팀의 이벤트는 소켓에 쓰지 않는다. */
    @Override
    public Message<?> beforeHandle(Message<?> message, MessageChannel channel, MessageHandler handler) {
        if (SimpMessageHeaderAccessor.getMessageType(message.getHeaders()) != SimpMessageType.MESSAGE) {
            return message;
        }
        String sessionId = SimpMessageHeaderAccessor.getSessionId(message.getHeaders());
        String subscriptionId = SimpMessageHeaderAccessor.getSubscriptionId(message.getHeaders());
        StompClientSessions.Client client = clients.client(sessionId);
        if (client == null || subscriptionId == null) {
            return null;
        }
        StompClientSessions.Subscription subscription = client.subscriptions.get(subscriptionId);
        String brokerDestination = SimpMessageHeaderAccessor.getDestination(message.getHeaders());
        String originalDestination = NativeMessageHeaderAccessor.getFirstNativeHeader(
                SimpMessageHeaderAccessor.ORIGINAL_DESTINATION, message.getHeaders());
        if (subscription == null || !subscription.matchesBrokerFrame(brokerDestination, originalDestination)) {
            return null;
        }
        try {
            YmsPrincipal principal = clients.requireAuthenticated(sessionId);
            if (subscription.projectId() != null) {
                access.requireChatParticipation(principal.userId(), subscription.projectId());
            } else if (subscription.workspaceId() != null) {
                if (!mayDeliverRoomUpdate(message, principal.userId(), subscription.workspaceId())) {
                    return null;
                }
            }
            return client.subscriptions.get(subscriptionId) == subscription ? message : null;
        } catch (ApiException exception) {
            registry.invalidate(sessionId, subscriptionId, client);
            return null;
        }
    }

    private boolean mayDeliverRoomUpdate(Message<?> message, long userId, long workspaceId) {
        if (!(message.getPayload() instanceof byte[] payload)) {
            return false;
        }
        try {
            JsonNode root = mapper.readTree(payload);
            if (root == null || !root.isObject() || positiveId(root.path("workspaceId")) != workspaceId) {
                return false;
            }
            long projectId = positiveId(root.path("projectId"));
            JsonNode type = root.path("type");
            if (projectId == 0 || !type.isString()) {
                return false;
            }
            return switch (type.stringValue()) {
                case "ROOM_UPDATED", "ROOM_STATE_CHANGED" -> access.requireChatParticipation(userId, projectId)
                        == workspaceId;
                case "ROOM_REMOVED" -> root.size() == 3 && access.participatedInChat(userId, workspaceId, projectId);
                default -> false;
            };
        } catch (JacksonException | ApiException exception) {
            // 프로젝트 한 곳에서 접근을 잃어도 다른 채팅방의 요약 구독은 유지한다.
            return false;
        }
    }

    private static long positiveId(JsonNode value) {
        return value.isIntegralNumber() && value.canConvertToLong() ? Math.max(0, value.longValue()) : 0;
    }
}
