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
    // 프로젝트 잠금 안에서 순차 발급한 최신 ID를 먼저 고정해야 커서 뒤로 이전 알림이 되살아나지 않는다.
    String INBOX = """
             WHERE n.userId = :userId AND (:workspaceId IS NULL OR n.workspaceId = :workspaceId)
               AND (n.notificationType <> 'NEW_CHAT' OR n.notificationId IN (
                   SELECT MAX(c.notificationId) FROM Notification c
                    WHERE c.userId = :userId AND c.notificationType = 'NEW_CHAT'
                    GROUP BY c.workspaceId, c.projectId
               ))
            """;

    // 알림 수와 달리 메시지 수는 채팅방의 실제 읽음 위치를 기준으로 한다.
    String CHAT_UNREAD = """
            (SELECT COUNT(msg.chatMessageId)
               FROM ProjectMember pm
               JOIN WorkspaceMember wm ON wm.workspaceMemberId = pm.workspaceMemberId
               JOIN VideoProject project ON project.projectId = pm.projectId AND project.deletedAt IS NULL
               JOIN Workspace team ON team.workspaceId = wm.workspaceId AND team.isDeleted = false
               LEFT JOIN ChatRoomRead r ON r.projectMemberId = pm.projectMemberId
               JOIN ChatMessage msg ON msg.projectId = pm.projectId
                AND msg.senderProjectMemberId <> pm.projectMemberId
                AND (r.lastReadMessageId IS NULL OR msg.chatMessageId > r.lastReadMessageId)
              WHERE pm.projectId = n.projectId AND wm.userId = n.userId AND wm.workspaceId = n.workspaceId
                AND wm.status = 'ACTIVE' AND pm.isActive = true AND pm.permissionLevel IN ('EDIT', 'VIEW')
            )
            """;

    // 동기화 도입 전에 대화만 읽은 방도 미확인 배지에 남기지 않는다.
    String UNREAD = "n.readAt IS NULL AND (n.notificationType <> 'NEW_CHAT' OR " + CHAT_UNREAD + " > 0)";

    /** 목록 필터나 커서와 별개로 현재 수신자의 미확인 건수를 반환한다. */
    @Query("SELECT COUNT(n) FROM Notification n " + INBOX + " AND " + UNREAD)
    long countUnread(@Param("userId") long userId, @Param("workspaceId") Long workspaceId);

    /** 동일 시각의 알림은 ID로 정렬하고 표시용 이름과 읽음 여부를 함께 읽는다. */
    @Query("""
            SELECT new com.yms.notification.dto.NotificationList$Item(
                   n.notificationId, n.notificationType, n.workspaceId, n.projectId, n.projectTaskId, n.settlementId
                 , n.workspaceInvitationId, p.title, actor.name, n.messageSummary, n.createdAt
                 , CASE WHEN
            """ + UNREAD + """
                   THEN false ELSE true END
                 , CASE WHEN n.notificationType = 'NEW_CHAT' THEN
            """ + CHAT_UNREAD + """
                   ELSE NULL END)
              FROM Notification n LEFT JOIN n.project p LEFT JOIN n.actorUser actor
            """ + INBOX + """
               AND (:unreadOnly = false OR
            """ + UNREAD + """
               )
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

    /** 프로젝트 잠금 아래 해당 수신자의 채팅 알림만 처리한다. */
    @Modifying
    @Query("""
            UPDATE Notification n SET n.readAt = :now
             WHERE n.userId = :userId AND n.projectId = :projectId
               AND n.notificationType = 'NEW_CHAT' AND n.readAt IS NULL
            """)
    int markChatRead(@Param("userId") long userId, @Param("projectId") long projectId, @Param("now") Instant now);

    /** 제작팀 조건을 충족하는 미확인 알림에만 최초 읽음 시각을 기록한다. */
    @Modifying
    @Query("""
            UPDATE Notification n SET n.readAt = :now
             WHERE n.userId = :userId AND n.readAt IS NULL
               AND (:workspaceId IS NULL OR n.workspaceId = :workspaceId)
            """)
    int markAllRead(@Param("userId") long userId, @Param("workspaceId") Long workspaceId, @Param("now") Instant now);
}
