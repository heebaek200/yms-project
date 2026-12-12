package com.yms._core.realtime;

import java.io.IOException;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.security.PolicyConsentService;
import com.yms._core.security.YmsPrincipal;
import com.yms.auth.service.SessionRevoked;
import com.yms.auth.service.SessionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;

/** 연결별 인증 상태와 구독을 관리하고 종료된 서버 세션의 소켓을 닫는다. */
@Component
public class StompClientSessions {
    private static final Logger log = LoggerFactory.getLogger(StompClientSessions.class);

    private final SessionService sessions;
    private final PolicyConsentService consent;
    private final Map<String, Client> clients = new ConcurrentHashMap<>();

    /** 인증 수명과 동의 상태를 재확인할 서비스를 받는다. */
    public StompClientSessions(SessionService sessions, PolicyConsentService consent) {
        this.sessions = sessions;
        this.consent = consent;
    }

    /** 웹소켓 연결의 생성 및 종료를 추적하는 데코레이터를 제공한다. */
    public WebSocketHandler decorate(WebSocketHandler handler) {
        return new WebSocketHandlerDecorator(handler) {
            /** STOMP 인증 전 웹소켓 연결을 등록한다. */
            @Override
            public void afterConnectionEstablished(WebSocketSession socket) throws Exception {
                clients.put(socket.getId(), new Client(socket));
                try {
                    super.afterConnectionEstablished(socket);
                } catch (Exception exception) {
                    clients.remove(socket.getId());
                    throw exception;
                }
            }

            /** 종료된 웹소켓의 인증과 구독을 제거한다. */
            @Override
            public void afterConnectionClosed(WebSocketSession socket, CloseStatus status) throws Exception {
                clients.remove(socket.getId());
                super.afterConnectionClosed(socket, status);
            }
        };
    }

    /** 커밋된 세션 폐기 이벤트에 대응하여 해당 REST 세션에 연결된 소켓을 종료한다. */
    @TransactionalEventListener
    public void onSessionRevoked(SessionRevoked event) {
        clients.values().stream().filter(client -> client.principal != null
                && client.principal.sessionId() == event.sessionId()).forEach(this::close);
    }

    /** 수명이 끝난 연결을 후속 사용자 요청이나 heartbeat가 없어도 종료한다. */
    @Scheduled(fixedDelay = 1_000L)
    public void closeExpiredConnections() {
        clients.values().stream().filter(client -> client.principal != null)
                .filter(client -> !sessions.isCurrent(client.principal)).forEach(this::close);
    }

    /** 업무 전송 핸들러가 입력·참여 권한을 검증하고 전송을 수용한 트랜잭션에서 활동을 기록한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordAcceptedSend(YmsPrincipal principal) {
        sessions.recordActivity(principal);
    }

    void connect(String id, YmsPrincipal principal) {
        Client client = requireClient(id);
        if (client.principal != null) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        consent.requireCurrent(principal.userId());
        client.principal = principal;
        requireAuthenticated(id);
    }

    YmsPrincipal requireAuthenticated(String id) {
        YmsPrincipal principal = requireClient(id).principal;
        if (principal == null || !sessions.isCurrent(principal)) {
            throw new ApiException(ApiErrorCode.UNAUTHORIZED_SESSION);
        }
        consent.requireCurrent(principal.userId());
        return principal;
    }

    Client client(String id) {
        return id == null ? null : clients.get(id);
    }

    Client requireClient(String id) {
        Client client = client(id);
        if (client == null) {
            throw new ApiException(ApiErrorCode.UNAUTHORIZED_SESSION);
        }
        return client;
    }

    void forEachClient(BiConsumer<String, Client> action) {
        clients.forEach(action);
    }

    private void close(Client client) {
        if (!clients.remove(client.socket.getId(), client)) {
            return;
        }
        try {
            if (client.socket.isOpen()) {
                client.socket.close(CloseStatus.POLICY_VIOLATION);
            }
        } catch (IOException exception) {
            log.warn("WebSocket could not be closed after its server session ended");
        }
    }

    static final class Client {
        private final WebSocketSession socket;
        private volatile YmsPrincipal principal;
        final Map<String, Subscription> subscriptions = new ConcurrentHashMap<>();
        final Set<String> usedSubscriptionIds = new HashSet<>();
        volatile String controlId;

        private Client(WebSocketSession socket) {
            this.socket = socket;
        }

        YmsPrincipal principal() {
            return principal;
        }
    }

    record Subscription(String requestedDestination, Long workspaceId, Long projectId, String brokerDestination) {
        Subscription(String requestedDestination, Long workspaceId, Long projectId) {
            this(requestedDestination, workspaceId, projectId, null);
        }

        Subscription registeredAt(String destination) {
            return new Subscription(requestedDestination, workspaceId, projectId, destination);
        }

        boolean matchesBrokerFrame(String destination, String originalDestination) {
            if (brokerDestination == null || !brokerDestination.equals(destination)) {
                return false;
            }
            boolean userDestination = requestedDestination.startsWith("/user/");
            return userDestination ? requestedDestination.equals(originalDestination)
                    : originalDestination == null || requestedDestination.equals(originalDestination);
        }
    }
}
