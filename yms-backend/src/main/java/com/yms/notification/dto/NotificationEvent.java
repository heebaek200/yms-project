package com.yms.notification.dto;

import java.time.Instant;

/** 수신자의 실시간 구독으로 전송하는 저장된 알림입니다. */
public record NotificationEvent(boolean success, long notificationId, String notificationType, Long workspaceId,
        Long projectId, Long taskId, Long settlementId, Long workspaceInvitationId, String projectTitle,
        String senderName, String messageSummary, Instant timestamp) {
}
