package com.yms.project.service;

import java.util.Map;

import com.yms._core.realtime.StompReplies;
import com.yms.notification.service.NotificationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;

/** 프로젝트 변경을 커밋한 이후 채팅방 목록 연결에 필요한 식별 이벤트를 보냅니다. */
@Service
public class ProjectRoomEvents {
    private static final Logger LOG = LoggerFactory.getLogger(ProjectRoomEvents.class);
    private final ApplicationEventPublisher events;
    private final StompReplies stomp;
    private final NotificationService notifications;

    /** 커밋 이후 이벤트 발행과 STOMP 세션별 송신을 연결합니다. */
    public ProjectRoomEvents(ApplicationEventPublisher events, StompReplies stomp, NotificationService notifications) {
        this.events = events;
        this.stomp = stomp;
        this.notifications = notifications;
    }

    /** 방 참여·제목·보관 상태를 변경한 트랜잭션에서 알림을 예약합니다. */
    public void stateChanged(long userId, long workspaceId, long projectId) {
        events.publishEvent(new RoomState(userId, workspaceId, projectId, "ROOM_STATE_CHANGED"));
    }

    /** 방 참여나 접근이 사라진 사용자에게 기존 제작팀 목록을 다시 확인하도록 알립니다. */
    public void removed(long userId, long workspaceId, long projectId) {
        events.publishEvent(new RoomState(userId, workspaceId, projectId, "ROOM_REMOVED"));
        notifications.chatAccessLost(userId);
    }

    @TransactionalEventListener
    void deliver(RoomState room) {
        try {
            stomp.sendToUser(room.userId(), "/user/queue/chat-room-updates", Map.of("type", room.type(),
                    "workspaceId", room.workspaceId(), "projectId", room.projectId()));
        } catch (RuntimeException failure) {
            LOG.warn("제작팀 채팅방 상태 변경을 실시간으로 전달하지 못했습니다.");
        }
    }

    private record RoomState(long userId, long workspaceId, long projectId, String type) {
    }
}
