package com.yms._core.realtime;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.security.ResourceAccessGuard;
import com.yms._core.security.YmsPrincipal;
import com.yms.auth.service.SessionService;
import org.springframework.http.HttpHeaders;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** STOMP 연결 및 발행·구독의 허용 범위와 사용자 권한을 검증한다. */
@Component
public class StompInboundGuard implements ChannelInterceptor {
    static final String CHAT_ROOM_UPDATES = "/user/queue/chat-room-updates";
    private static final String NOTIFICATIONS = "/user/queue/notifications";
    private static final Pattern UUID = Pattern.compile("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
    private static final Pattern PROJECT_TOPIC = Pattern.compile("/topic/projects/([1-9][0-9]{0,18})");
    private static final Pattern PROJECT_SEND = Pattern.compile("/app/projects/([1-9][0-9]{0,18})/messages");
    private static final Pattern POSITIVE_ID = Pattern.compile("[1-9][0-9]{0,18}");

    private final SessionService sessions;
    private final StompClientSessions clients;
    private final ResourceAccessGuard access;
    private final StompReplies replies;
    private final JsonMapper mapper;

    /** REST와 같은 세션·접근 검사 및 오류 응답을 사용한다. */
    public StompInboundGuard(SessionService sessions, StompClientSessions clients, ResourceAccessGuard access,
            StompReplies replies, JsonMapper mapper) {
        this.sessions = sessions;
        this.clients = clients;
        this.access = access;
        this.replies = replies;
        this.mapper = mapper;
    }

    /** 승인된 프레임만 브로커 또는 애플리케이션 핸들러로 전달한다. */
    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor headers = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (headers == null) {
            return message;
        }
        String sessionId = headers.getSessionId();
        StompCommand command = headers.getCommand();
        String authorization = singleHeader(headers, HttpHeaders.AUTHORIZATION);
        // 자격 증명을 처리 결과, 이벤트, 예외나 다운스트림 채널에 남기지 않는다.
        headers.toNativeHeaderMap().keySet().stream().filter(HttpHeaders.AUTHORIZATION::equalsIgnoreCase)
                .forEach(headers::removeNativeHeader);
        if (headers.getNativeHeader(SimpMessageHeaderAccessor.ORIGINAL_DESTINATION) != null) {
            // 클라이언트 입력만 제거하고 Spring이 내부에서 만든 불변 종료 프레임은 그대로 보낸다.
            headers.removeNativeHeader(SimpMessageHeaderAccessor.ORIGINAL_DESTINATION);
        }
        if (command == null || command == StompCommand.DISCONNECT) {
            return message;
        }
        try {
            if (command == StompCommand.CONNECT || command == StompCommand.STOMP) {
                YmsPrincipal principal = sessions.authenticateBearer(authorization);
                clients.connect(sessionId, principal);
                headers.setUser(principal);
                return message;
            }

            YmsPrincipal principal = clients.requireAuthenticated(sessionId);
            headers.setUser(principal);
            return switch (command) {
                case SUBSCRIBE -> subscribe(message, headers, principal);
                case UNSUBSCRIBE -> unsubscribe(message, headers);
                case SEND -> authorizeSend(message, headers, principal);
                default -> throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
            };
        } catch (ApiException exception) {
            replies.rejectConnection(sessionId, exception.code());
            return null;
        }
    }

    private Message<?> subscribe(Message<?> message, StompHeaderAccessor headers, YmsPrincipal principal) {
        String sessionId = headers.getSessionId();
        StompClientSessions.Client client = clients.requireClient(sessionId);
        String subscriptionId = headers.getSubscriptionId();
        String destination = headers.getDestination();
        if (!isUuid(subscriptionId) || destination == null || destination.isBlank() || destination.length() > 200) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        boolean control = StompReplies.CONTROL_DESTINATION.equals(destination);
        try {
            synchronized (client) {
                if (!client.usedSubscriptionIds.add(subscriptionId.toLowerCase(Locale.ROOT))
                        || (control && hasControlSubscription(client)) || (!control && client.controlId == null)) {
                    throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
                }
                verifyAck(headers);
                StompClientSessions.Subscription subscription = authorizeSubscription(headers, destination, principal);
                client.subscriptions.put(subscriptionId, subscription);
            }
            return message;
        } catch (ApiException exception) {
            if (control || client.controlId == null) {
                throw exception;
            }
            replies.sendSubscriptionStatus(sessionId, subscriptionId, destination, exception.code());
            return null;
        }
    }

    private static boolean hasControlSubscription(StompClientSessions.Client client) {
        return client.subscriptions.values().stream().anyMatch(subscription ->
                StompReplies.CONTROL_DESTINATION.equals(subscription.requestedDestination()));
    }

    private StompClientSessions.Subscription authorizeSubscription(StompHeaderAccessor headers, String destination,
            YmsPrincipal principal) {
        if (StompReplies.CONTROL_DESTINATION.equals(destination) || NOTIFICATIONS.equals(destination)
                || StompReplies.CHAT_RESULTS.equals(destination)) {
            return new StompClientSessions.Subscription(destination, null, null);
        }
        if (CHAT_ROOM_UPDATES.equals(destination)) {
            long workspaceId = positiveId(singleHeader(headers, "workspaceId"));
            access.requireWorkspaceMembership(principal.userId(), workspaceId);
            return new StompClientSessions.Subscription(destination, workspaceId, null);
        }
        long projectId = projectId(PROJECT_TOPIC, destination);
        long workspaceId = access.requireChatParticipation(principal.userId(), projectId);
        return new StompClientSessions.Subscription(destination, workspaceId, projectId);
    }

    private Message<?> unsubscribe(Message<?> message, StompHeaderAccessor headers) {
        StompClientSessions.Client client = clients.requireClient(headers.getSessionId());
        String id = headers.getSubscriptionId();
        if (id == null || !isUuid(id)) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        if (id.equals(client.controlId)) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        synchronized (client) {
            client.subscriptions.remove(id);
        }
        return message;
    }

    private Message<?> authorizeSend(Message<?> message, StompHeaderAccessor headers, YmsPrincipal principal) {
        long projectId = projectId(PROJECT_SEND, headers.getDestination());
        String clientMessageId = clientMessageId(message);
        try {
            access.requireChatParticipation(principal.userId(), projectId);
            if (clientMessageId == null) {
                throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
            }
        } catch (ApiException exception) {
            replies.rejectChatSend(headers.getSessionId(), projectId, clientMessageId, exception.code());
            return null;
        }
        return message;
    }

    private String clientMessageId(Message<?> message) {
        if (!(message.getPayload() instanceof byte[] payload)) {
            return null;
        }
        try {
            JsonNode json = mapper.readTree(payload);
            JsonNode id = json == null ? null : json.path("clientMessageId");
            String value = id != null && id.isString() ? id.stringValue() : null;
            return isUuid(value) ? value.toLowerCase(Locale.ROOT) : null;
        } catch (JacksonException exception) {
            return null;
        }
    }

    private static void verifyAck(StompHeaderAccessor headers) {
        List<String> values = headers.getNativeHeader("ack");
        if (values != null && (values.size() != 1 || !"auto".equals(values.getFirst()))) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
    }

    private static long projectId(Pattern pattern, String destination) {
        if (destination != null) {
            Matcher matcher = pattern.matcher(destination);
            if (matcher.matches()) {
                return positiveId(matcher.group(1));
            }
        }
        throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
    }

    private static long positiveId(String value) {
        if (value != null && POSITIVE_ID.matcher(value).matches()) {
            try {
                return Long.parseLong(value);
            } catch (NumberFormatException exception) {
                throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
            }
        }
        throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
    }

    private static String singleHeader(StompHeaderAccessor headers, String name) {
        List<String> values = headers.getNativeHeader(name);
        return values != null && values.size() == 1 ? values.getFirst() : null;
    }

    private static boolean isUuid(String value) {
        return value != null && UUID.matcher(value).matches();
    }
}
