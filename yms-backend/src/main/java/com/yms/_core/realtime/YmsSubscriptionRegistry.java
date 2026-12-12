package com.yms._core.realtime;

import java.util.List;

import com.yms._core.security.YmsPrincipal;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.broker.DefaultSubscriptionRegistry;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.NativeMessageHeaderAccessor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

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
        if (client == null) {
            return;
        }
        String originalDestination = NativeMessageHeaderAccessor.getFirstNativeHeader(
                SimpMessageHeaderAccessor.ORIGINAL_DESTINATION, message.getHeaders());
        StompClientSessions.Subscription registered;
        synchronized (client) {
            StompClientSessions.Subscription pending = client.subscriptions.get(subscriptionId);
            if (pending == null || pending.brokerDestination() != null) {
                return;
            }
            registered = pending.registeredAt(destination);
            boolean userDestination = pending.requestedDestination().startsWith("/user/");
            boolean matchingRoute = userDestination ? destination.startsWith("/queue/")
                    : destination.equals(pending.requestedDestination()) && originalDestination == null;
            if (!matchingRoute || !registered.matchesBrokerFrame(destination, originalDestination)) {
                return;
            }
            super.addSubscriptionInternal(sessionId, subscriptionId, destination, message);
            client.subscriptions.put(subscriptionId, registered);
            if (StompReplies.CONTROL_DESTINATION.equals(registered.requestedDestination())) {
                client.controlId = subscriptionId;
            }
        }
        if (client.subscriptions.get(subscriptionId) == registered) {
            replies.sendSubscriptionStatus(sessionId, subscriptionId, registered.requestedDestination(), null);
        }
    }

    void invalidate(String sessionId, String subscriptionId, StompClientSessions.Client client) {
        synchronized (client) {
            if (client.subscriptions.remove(subscriptionId) != null) {
                SimpMessageHeaderAccessor headers = SimpMessageHeaderAccessor.create(SimpMessageType.UNSUBSCRIBE);
                headers.setSessionId(sessionId);
                headers.setSubscriptionId(subscriptionId);
                unregisterSubscription(MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders()));
            }
        }
    }

    /** 권한 상실이 커밋되면 해당 토픽을 해제하되 식별자 이벤트용 제작팀 큐는 유지한다. */
    @TransactionalEventListener
    public void onChatAccessLost(ChatAccessLost event) {
        clients.forEachClient((sessionId, client) -> {
            YmsPrincipal principal = client.principal();
            if (principal == null) {
                return;
            }
            synchronized (client) {
                List<String> candidates = client.subscriptions.entrySet().stream()
                        .filter(entry -> event.matches(principal.userId(), entry.getValue()))
                        .map(entry -> entry.getKey()).toList();
                for (String id : candidates) {
                    invalidate(sessionId, id, client);
                }
            }
        });
    }
}
