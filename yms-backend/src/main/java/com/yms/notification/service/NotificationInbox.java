package com.yms.notification.service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.notification.dto.NotificationList;
import com.yms.notification.repository.NotificationRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 인증 사용자에게 귀속된 알림만 조회하고 최초 읽음 시각을 기록한다. */
@Service
public class NotificationInbox {
    private final NotificationRepository notifications;
    private final Clock clock;

    /** 현재 수신자의 알림 저장소와 읽음 시각에 사용할 시계를 받는다. */
    public NotificationInbox(NotificationRepository notifications, Clock clock) {
        this.notifications = notifications;
        this.clock = clock;
    }

    /** 미확인 건수와 지정한 알림 페이지를 같은 데이터베이스 스냅샷에서 조회한다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public NotificationList list(long userId, Long workspaceId, boolean unreadOnly, int limit,
            NotificationList.Cursor before) {
        long unreadCount = notifications.countUnread(userId, workspaceId);
        List<NotificationList.Item> rows = notifications.findInbox(userId, workspaceId, unreadOnly,
                before == null ? null : before.timestamp(), before == null ? null : before.notificationId(),
                PageRequest.of(0, limit + 1));
        if (rows.size() <= limit) {
            return new NotificationList(unreadCount, null, rows);
        }
        NotificationList.Item last = rows.get(limit - 1);
        return new NotificationList(unreadCount, new NotificationList.Cursor(last.timestamp(), last.notificationId()),
                List.copyOf(rows.subList(0, limit)));
    }

    /** 자신의 알림 한 건을 읽음으로 처리하고 기존 읽음 시각을 유지한다. */
    @Transactional
    public void read(long userId, long notificationId) {
        int changed = notifications.markRead(userId, notificationId, now());
        if (changed == 0 && !notifications.existsByNotificationIdAndUserId(notificationId, userId)) {
            throw new ApiException(ApiErrorCode.NOTIFICATION_NOT_FOUND);
        }
    }

    /** 제작팀 조건에 해당하는 자신의 미확인 알림을 한 번에 읽음 처리한다. */
    @Transactional
    public void readAll(long userId, Long workspaceId) {
        notifications.markAllRead(userId, workspaceId, now());
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }
}
