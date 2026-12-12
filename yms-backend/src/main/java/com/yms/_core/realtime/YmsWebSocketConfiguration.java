package com.yms._core.realtime;

import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.support.InterceptableChannel;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;
import org.springframework.web.socket.server.HandshakeInterceptor;

/** 동일 출처 WebSocket과 내장 STOMP 브로커를 연결한다. */
@Configuration(proxyBeanMethods = false)
@EnableWebSocketMessageBroker
public class YmsWebSocketConfiguration implements WebSocketMessageBrokerConfigurer {
    private final String webOrigin;
    private final StompInboundGuard inbound;
    private final StompOutboundGuard outbound;
    private final StompClientSessions clients;
    private final YmsStompErrorHandler errors;
    private final ObjectProvider<TaskScheduler> heartbeatScheduler;

    /** 출처 검사, STOMP 접근 검사 및 브로커 heartbeat에 필요한 구성요소를 받는다. */
    public YmsWebSocketConfiguration(@Value("${yms.web-origin}") String webOrigin, StompInboundGuard inbound,
            StompOutboundGuard outbound, StompClientSessions clients, YmsStompErrorHandler errors,
            @Qualifier("ymsStompHeartbeatScheduler") ObjectProvider<TaskScheduler> heartbeatScheduler) {
        this.webOrigin = webOrigin;
        this.inbound = inbound;
        this.outbound = outbound;
        this.clients = clients;
        this.errors = errors;
        this.heartbeatScheduler = heartbeatScheduler;
    }

    /** 양방향 STOMP heartbeat를 실행할 스케줄러를 제공한다. */
    @Bean
    public static ThreadPoolTaskScheduler ymsStompHeartbeatScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(2);
        scheduler.setThreadNamePrefix("yms-stomp-");
        return scheduler;
    }

    /** 브로커가 시작하기 전에 구독 레지스트리와 전송 권한 검사를 연결한다. */
    @Bean
    public SmartInitializingSingleton ymsBrokerSetup(SimpleBrokerMessageHandler broker,
            YmsSubscriptionRegistry subscriptions) {
        return () -> {
            broker.setSubscriptionRegistry(subscriptions);
            // 순서 보존 콜백이 먼저 등록되어야 권한 검사에서 버린 프레임도 전송 큐를 진행시킨다.
            InterceptableChannel channel = (InterceptableChannel) broker.getClientOutboundChannel();
            channel.addInterceptor(outbound);
        };
    }

    /** 동일 출처의 네이티브 WebSocket과 STOMP 오류 프레임을 설정한다. */
    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.setErrorHandler(errors);
        registry.setPreserveReceiveOrder(true);
        registry.addEndpoint("/ws").setAllowedOrigins(webOrigin).addInterceptors(new RequiredOrigin(webOrigin));
    }

    /** 사용자 큐와 프로젝트 토픽의 내장 브로커 및 10초 heartbeat를 설정한다. */
    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.setApplicationDestinationPrefixes("/app");
        registry.setUserDestinationPrefix("/user");
        registry.setPreservePublishOrder(true);
        registry.enableSimpleBroker("/queue", "/topic").setTaskScheduler(heartbeatScheduler.getObject())
                .setHeartbeatValue(new long[] {10_000, 10_000});
    }

    /** STOMP 수신 시 세션과 주소별 접근을 확인한다. */
    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(inbound);
    }

    /** 폐기된 세션의 연결을 즉시 찾을 수 있도록 웹소켓을 등록한다. */
    @Override
    public void configureWebSocketTransport(WebSocketTransportRegistration registration) {
        registration.addDecoratorFactory(clients::decorate);
    }

    private record RequiredOrigin(String expected) implements HandshakeInterceptor {

        /** 브라우저 출처가 없거나 다르면 WebSocket 업그레이드를 거부한다. */
        @Override
        public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                WebSocketHandler wsHandler, Map<String, Object> attributes) {
            List<String> origins = request.getHeaders().get(HttpHeaders.ORIGIN);
            if (origins != null && origins.size() == 1 && expected.equals(origins.getFirst())) {
                return true;
            }
            response.setStatusCode(HttpStatus.FORBIDDEN);
            return false;
        }

        /** 업그레이드 이후 남겨야 할 출처 검증 상태는 없다. */
        @Override
        public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler wsHandler,
                Exception exception) {
        }
    }
}
