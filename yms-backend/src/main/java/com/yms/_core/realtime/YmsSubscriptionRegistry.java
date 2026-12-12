package com.yms._core.realtime;

import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.broker.DefaultSubscriptionRegistry;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Component;

/** 내장 브로커의 등록이 끝난 구독에만 같은 세션으로 READY를 보낸다. */
@Component
public final class YmsSubscriptionRegistry extends DefaultSubscriptionRegistry {
    private final StompClientSessions clients;
    private final StompReplies replies;

    /** 구독 원본과 연결별 응답을 브로커의 등록 처리에 연결한다. */
    public YmsSubscriptionRegistry(StompClientSessions clients, StompReplies replies) {
        this.clients = clients;
        this.replies = replies;
    }

    @Override
    protected void addSubscriptionInternal(String sessionId, String subscriptionId, String destination,
            Message<?> message) {
        StompClientSessions.Client client = clients.client(sessionId);
        StompClientSessions.Subscription subscription = client == null ? null : client.subscriptions.get(subscriptionId);
        if (subscription == null) {
            return;
        }
        super.addSubscriptionInternal(sessionId, subscriptionId, destination, message);
        if (StompReplies.CONTROL_DESTINATION.equals(subscription.requestedDestination())) {
            client.controlId = subscriptionId;
        }
        replies.sendSubscriptionStatus(sessionId, subscriptionId, subscription.requestedDestination(), null);
    }

    void invalidate(String sessionId, String subscriptionId, StompClientSessions.Client client) {
        client.subscriptions.remove(subscriptionId);
        SimpMessageHeaderAccessor headers = SimpMessageHeaderAccessor.create(SimpMessageType.UNSUBSCRIBE);
        headers.setSessionId(sessionId);
        headers.setSubscriptionId(subscriptionId);
        unregisterSubscription(MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders()));
    }
}
