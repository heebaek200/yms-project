package com.yms.chat.service;

import java.util.List;

import com.yms._core.realtime.StompReplies;
import com.yms.chat.dto.ChatMessageView;
import com.yms.chat.dto.ChatRoomView;
import com.yms.chat.repository.ChatQueries.RoomSnapshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/** 수신 권한을 검사하는 STOMP 채널로 커밋된 채팅 이벤트를 전달합니다. */
@Component
class ChatLiveEvents {
    private static final Logger LOG = LoggerFactory.getLogger(ChatLiveEvents.class);
    private final ApplicationEventPublisher events;
    private final StompReplies stomp;

    ChatLiveEvents(ApplicationEventPublisher events, StompReplies stomp) {
        this.events = events;
        this.stomp = stomp;
    }

    void newMessage(ChatMessageView message, long workspaceId, List<RoomSnapshot> rooms) {
        events.publishEvent(new MessageCommitted(message));
        for (RoomSnapshot room : rooms) {
            roomUpdated(workspaceId, room);
        }
    }

    void roomUpdated(long workspaceId, RoomSnapshot room) {
        events.publishEvent(new RoomCommitted(room.userId(), new RoomUpdate("ROOM_UPDATED", workspaceId,
                room.room().projectId(), room.room())));
    }

    @TransactionalEventListener
    void publishMessage(MessageCommitted event) {
        try {
            stomp.sendToTopic("/topic/projects/" + event.message().projectId(), event.message());
        } catch (RuntimeException failure) {
            LOG.warn("커밋된 메시지를 채팅방에 실시간으로 전달하지 못했습니다.", failure);
        }
    }

    @TransactionalEventListener
    void publishRoom(RoomCommitted event) {
        try {
            stomp.sendToUser(event.userId(), "/user/queue/chat-room-updates", event.update());
        } catch (RuntimeException failure) {
            LOG.warn("커밋된 채팅방 요약을 실시간으로 전달하지 못했습니다.", failure);
        }
    }

    private record MessageCommitted(ChatMessageView message) {
    }

    private record RoomCommitted(long userId, RoomUpdate update) {
    }

    private record RoomUpdate(String type, long workspaceId, long projectId, ChatRoomView room) {
    }
}
