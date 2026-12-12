package com.yms.project.dto;

import java.time.Instant;

/** 참여자 및 소유권 변경 이력의 표시 항목입니다. */
public record ProjectMemberHistoryItem(long historyId, String eventType, String label, String fromPermission,
                                       String toPermission, String changeSource, String changedByName,
                                       Instant changedAt) {
}
