package com.yms.notification.repository;

import java.time.Instant;
import java.util.List;

import com.yms.notification.dto.NotificationList;
import com.yms.notification.entity.Notification;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 사용자에게 전달된 알림의 기본 저장과 조회를 제공합니다. */
public interface NotificationRepository extends JpaRepository<Notification, Long> {
    /** 목록 필터나 커서와 별개로 현재 수신자의 미확인 건수를 반환한다. */
    @Query("""
            SELECT COUNT(n) FROM Notification n
             WHERE n.userId = :userId AND n.readAt IS NULL
               AND (:workspaceId IS NULL OR n.workspaceId = :workspaceId)
            """)
    long countUnread(@Param("userId") long userId, @Param("workspaceId") Long workspaceId);

    /** 동일 시각의 알림은 ID로 정렬하고 표시용 이름과 읽음 여부를 함께 읽는다. */
    @Query("""
            SELECT new com.yms.notification.dto.NotificationList$Item(
                   n.notificationId, n.notificationType, n.workspaceId, n.projectId, n.projectTaskId, n.settlementId
                 , n.workspaceInvitationId, p.title, actor.name, n.messageSummary, n.createdAt
                 , CASE WHEN n.readAt IS NULL THEN false ELSE true END)
              FROM Notification n LEFT JOIN n.project p LEFT JOIN n.actorUser actor
             WHERE n.userId = :userId AND (:workspaceId IS NULL OR n.workspaceId = :workspaceId)
               AND (:unreadOnly = false OR n.readAt IS NULL)
               AND (:before IS NULL OR n.createdAt < :before
                    OR (n.createdAt = :before AND n.notificationId < :beforeId))
             ORDER BY n.createdAt DESC, n.notificationId DESC
            """)
    List<NotificationList.Item> findInbox(@Param("userId") long userId, @Param("workspaceId") Long workspaceId,
            @Param("unreadOnly") boolean unreadOnly, @Param("before") Instant before, @Param("beforeId") Long beforeId,
            Pageable pageable);

    /** 단건 읽음이 적용되지 않았을 때 동일 수신자의 기존 알림 여부를 확인한다. */
    boolean existsByNotificationIdAndUserId(long notificationId, long userId);

    /** 다른 수신자와 이미 읽은 건의 시각을 보존한다. */
    @Modifying
    @Query("""
            UPDATE Notification n SET n.readAt = :now
             WHERE n.userId = :userId AND n.notificationId = :notificationId AND n.readAt IS NULL
            """)
    int markRead(@Param("userId") long userId, @Param("notificationId") long notificationId, @Param("now") Instant now);

    /** 제작팀 조건을 충족하는 미확인 알림에만 최초 읽음 시각을 기록한다. */
    @Modifying
    @Query("""
            UPDATE Notification n SET n.readAt = :now
             WHERE n.userId = :userId AND n.readAt IS NULL
               AND (:workspaceId IS NULL OR n.workspaceId = :workspaceId)
            """)
    int markAllRead(@Param("userId") long userId, @Param("workspaceId") Long workspaceId, @Param("now") Instant now);
}
