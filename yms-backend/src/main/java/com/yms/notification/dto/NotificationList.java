package com.yms.notification.dto;

import java.time.Instant;
import java.util.List;

/** 현재 사용자의 알림과 같은 조회 조건으로 이어 볼 커서를 전달한다. */
public record NotificationList(long unreadCount, Cursor nextCursor, List<Item> notifications) {

    /** 시간과 ID가 같은 순서로 정렬되는 페이지 경계를 나타낸다. */
    public record Cursor(Instant timestamp, long notificationId) {
    }

    /** 화면 이동에 필요한 대상, 작성자 및 읽음 상태를 전달한다. */
    public record Item(long notificationId, String notificationType, Long workspaceId, Long projectId,
            Long taskId, Long settlementId, Long workspaceInvitationId, String projectTitle, String senderName,
            String messageSummary, Instant timestamp, boolean read, Long chatUnreadCount) {
    }
}
