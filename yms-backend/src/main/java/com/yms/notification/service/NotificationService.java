package com.yms.notification.service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import com.yms._core.realtime.StompReplies;
import com.yms.notification.dto.NotificationEvent;
import com.yms.notification.entity.Notification;
import com.yms.notification.repository.NotificationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

/** 업무와 함께 알림을 저장하고 커밋된 알림만 실시간으로 전달합니다. */
@Service
public class NotificationService {
    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);
    private static final String DESTINATION = "/user/queue/notifications";

    private final NotificationRepository notifications;
    private final ApplicationEventPublisher events;
    private final StompReplies replies;
    private final Clock clock;

    /** 영속 저장과 커밋 후 송신에 필요한 공통 구성요소를 받습니다. */
    public NotificationService(NotificationRepository notifications, ApplicationEventPublisher events,
            StompReplies replies, Clock clock) {
        this.notifications = notifications;
        this.events = events;
        this.replies = replies;
        this.clock = clock;
    }

    /** 등록된 초대 수신자에게 초대와 같은 트랜잭션에서 알림을 저장합니다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void workspaceInvitation(long recipientUserId, long workspaceId, long invitationId, long actorUserId,
            String senderName, String message) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Notification notification = Notification.workspaceInvitation(recipientUserId, workspaceId, invitationId,
                actorUserId, message, now);
        store(notification, null, senderName);
    }

    /** 변경자 자신을 제외하고 Task 변경과 함께 수신자 알림을 저장한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void taskUpdate(long recipientUserId, long actorUserId, long workspaceId, long projectId, long taskId,
            String projectTitle, String senderName, String message) {
        if (recipientUserId != actorUserId) {
            Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
            store(Notification.taskUpdate(recipientUserId, workspaceId, projectId, taskId, actorUserId, message, now),
                    projectTitle, senderName);
        }
    }

    private void store(Notification notification, String projectTitle, String senderName) {
        Notification saved = notifications.save(notification);
        NotificationEvent body = new NotificationEvent(true, saved.getNotificationId(), saved.getNotificationType(),
                saved.getWorkspaceId(), saved.getProjectId(), saved.getProjectTaskId(), saved.getSettlementId(),
                saved.getWorkspaceInvitationId(), projectTitle, senderName, saved.getMessageSummary(),
                saved.getCreatedAt());
        events.publishEvent(new Stored(saved.getUserId(), body));
    }

    /** 새 메시지와 함께 발신자를 제외한 수신자의 알림을 저장한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void chatMessage(long recipientUserId, long actorUserId, long workspaceId, long projectId,
            String projectTitle, String senderName, String messageSummary) {
        if (recipientUserId != actorUserId) {
            Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
            store(Notification.chatMessage(recipientUserId, workspaceId, projectId, actorUserId, messageSummary, now),
                    projectTitle, senderName);
        }
    }

    /** 채팅 읽음과 함께 알림을 처리하고 부분 읽음도 다른 탭의 메시지 수에 반영한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void chatRead(long userId, long projectId, long remaining, boolean advanced) {
        boolean cleared = remaining == 0 && notifications.markChatRead(userId, projectId,
                clock.instant().truncatedTo(ChronoUnit.SECONDS)) > 0;
        if (advanced || cleared) {
            events.publishEvent(new Stored(userId, new InboxChanged(true, "CHAT_READ")));
        }
    }

    /** 다른 제작팀을 보고 있는 탭도 접근 종료 후 방 정보 없이 전역 알림을 재조회한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void chatAccessLost(long userId) {
        events.publishEvent(new Stored(userId, new InboxChanged(true, "CHAT_ACCESS_LOST")));
    }

    /** 정산 상태 변경과 함께 대상자에게 알림을 저장한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void settlementUpdate(long recipientUserId, long actorUserId, long workspaceId, long settlementId,
            String senderName, String message) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        store(Notification.settlementUpdate(recipientUserId, workspaceId, settlementId, actorUserId, message, now),
                null, senderName);
    }

    @TransactionalEventListener
    void send(Stored stored) {
        try {
            replies.sendToUser(stored.userId(), DESTINATION, stored.body());
        } catch (RuntimeException exception) {
            // 이미 커밋한 알림은 재접속 후 REST 조회로 복구합니다.
            log.warn("알림을 실시간으로 전달하지 못했습니다.");
        }
    }

    private record InboxChanged(boolean success, String type) {
    }

    private record Stored(long userId, Object body) {
    }
}
