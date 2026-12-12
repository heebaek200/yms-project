package com.yms._core.realtime;

import com.yms._core.error.ApiErrorCode;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.user.SimpSession;
import org.springframework.messaging.simp.user.SimpUser;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeTypeUtils;
import tools.jackson.databind.json.JsonMapper;

/** STOMP 응답과 사용자 이벤트를 세션별 개인 큐로 전달한다. */
@Component
public class StompReplies {
    static final String CONTROL_DESTINATION = "/user/queue/subscription-status";
    static final String CHAT_RESULTS = "/user/queue/chat-message-results";

    private final ObjectProvider<SimpMessagingTemplate> template;
    private final ObjectProvider<MessageChannel> clientOutbound;
    private final ObjectProvider<SimpUserRegistry> users;
    private final YmsStompErrorHandler errors;
    private final JsonMapper mapper;

    /** 브로커 초기화 이후 메시지 전송이 가능하도록 전송기를 지연 조회한다. */
    public StompReplies(ObjectProvider<SimpMessagingTemplate> template,
            @Qualifier("clientOutboundChannel") ObjectProvider<MessageChannel> clientOutbound,
            ObjectProvider<SimpUserRegistry> users, YmsStompErrorHandler errors, JsonMapper mapper) {
        this.template = template;
        this.clientOutbound = clientOutbound;
        this.users = users;
        this.errors = errors;
        this.mapper = mapper;
    }

    /** 서버의 업무 핸들러가 현재 요청을 보낸 세션의 개인 큐로 응답할 수 있도록 한다. */
    public void sendToSession(String sessionId, String destination, Object body) {
        if (sessionId == null || !destination.startsWith("/user/queue/")) {
            throw new IllegalArgumentException("A STOMP session and user queue are required");
        }
        String target = "/user/" + sessionId + destination.substring("/user".length());
        SimpMessageHeaderAccessor headers = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        headers.setDestination(target);
        // UserDestinationMessageHandler는 세션과 대상 이름이 같을 때 해당 연결만 선택한다.
        headers.setSessionId(sessionId);
        sendJson(target, body, headers);
    }

    /** 구독자별 접근 검사를 적용하는 토픽 채널에 업무 메시지를 전달합니다. */
    public void sendToTopic(String destination, Object body) {
        if (!destination.startsWith("/topic/")) {
            throw new IllegalArgumentException("A STOMP topic is required");
        }
        SimpMessageHeaderAccessor headers = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        headers.setDestination(destination);
        sendJson(destination, body, headers);
    }

    /**
     * 사용자에게 등록된 각 STOMP 세션의 개인 큐로 이벤트를 전달한다.
     *
     * @param userId 대상 사용자 ID
     * @param destination 구독자가 사용하는 /user/queue/ 주소
     * @param body JSON 메시지 본문
     */
    public void sendToUser(long userId, String destination, Object body) {
        SimpUser user = users.getObject().getUser(Long.toString(userId));
        if (user == null) {
            return;
        }
        // 순서 보존 브로커의 첫 송신에서 헤더가 고정되므로 연결마다 새 메시지를 생성한다.
        for (SimpSession session : user.getSessions()) {
            sendToSession(session.getId(), destination, body);
        }
    }

    void sendSubscriptionStatus(String sessionId, String subscriptionId, String destination, ApiErrorCode error) {
        sendToSession(sessionId, CONTROL_DESTINATION, error == null
                ? new SubscriptionStatus(subscriptionId, destination, "READY", null, null)
                : new SubscriptionStatus(subscriptionId, destination, "REJECTED", error.name(), error.message()));
    }

    /** 업무 전송 실패를 이미 연결된 발신 세션에만 반환합니다. */
    public void rejectChatSend(String sessionId, long projectId, String clientMessageId, ApiErrorCode error) {
        sendToSession(sessionId, CHAT_RESULTS,
                new ChatFailure(projectId, clientMessageId, false, error.name(), error.message()));
    }

    void rejectConnection(String sessionId, ApiErrorCode code) {
        if (sessionId != null) {
            clientOutbound.getObject().send(errors.errorFrame(sessionId, code));
        }
    }

    private void sendJson(String destination, Object body, SimpMessageHeaderAccessor headers) {
        headers.setContentType(MimeTypeUtils.APPLICATION_JSON);
        headers.setLeaveMutable(true);
        template.getObject().send(destination, MessageBuilder.createMessage(mapper.writeValueAsBytes(body),
                headers.getMessageHeaders()));
    }

    private record SubscriptionStatus(String subscriptionId, String destination, String status, String errorCode,
                                      String message) {
    }

    private record ChatFailure(long projectId, String clientMessageId, boolean success, String errorCode,
                               String message) {
    }
}
