package com.yms.notification.controller;

import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.response.ApiResponse;
import com.yms._core.security.YmsPrincipal;
import com.yms.notification.dto.NotificationList;
import com.yms.notification.service.NotificationInbox;
import jakarta.validation.constraints.Positive;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 세션 사용자가 자신의 알림을 조회하고 읽음으로 처리한다. */
@RestController
@RequestMapping("/api/notifications")
public class NotificationApiController {
    private final NotificationInbox inbox;

    /** 알림 소유권과 페이지를 관리하는 서비스를 받는다. */
    public NotificationApiController(NotificationInbox inbox) {
        this.inbox = inbox;
    }

    /** 지정한 알림 페이지와 동일 범위의 전체 미확인 건수를 반환한다. */
    @GetMapping
    public ApiResponse<NotificationList> list(@AuthenticationPrincipal YmsPrincipal principal,
            @RequestParam(value = "workspaceId", required = false) String workspaceId,
            @RequestParam(value = "unreadOnly", required = false) String unreadOnly,
            @RequestParam(value = "limit", required = false) String limit,
            @RequestParam(value = "beforeTimestamp", required = false) String beforeTimestamp,
            @RequestParam(value = "beforeNotificationId", required = false) String beforeNotificationId) {
        boolean unread = unreadOnly == null || "true".equalsIgnoreCase(unreadOnly);
        if (!unread && !"false".equalsIgnoreCase(unreadOnly)) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        Long requestedLimit = positive(limit);
        if (requestedLimit != null && requestedLimit > 100) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        return ApiResponse.success(inbox.list(principal.userId(), positive(workspaceId), unread,
                requestedLimit == null ? 20 : requestedLimit.intValue(),
                cursor(beforeTimestamp, positive(beforeNotificationId))));
    }

    /** 해당 세션 사용자가 수신한 알림 한 건을 읽음으로 처리한다. */
    @PatchMapping("/{notificationId}/read")
    public ReadResult read(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable("notificationId") @Positive long notificationId) {
        inbox.read(principal.userId(), notificationId);
        return new ReadResult(true);
    }

    /** 세션 사용자의 미확인 알림을 지정한 제작팀 범위에서 읽음으로 처리한다. */
    @PatchMapping("/read-all")
    public ReadResult readAll(@AuthenticationPrincipal YmsPrincipal principal,
            @RequestParam(value = "workspaceId", required = false) String workspaceId) {
        inbox.readAll(principal.userId(), positive(workspaceId));
        return new ReadResult(true);
    }

    private static NotificationList.Cursor cursor(String timestamp, Long id) {
        if (timestamp == null && id == null) {
            return null;
        }
        if (timestamp == null || id == null) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        try {
            return new NotificationList.Cursor(OffsetDateTime.parse(timestamp).toInstant(), id);
        } catch (DateTimeParseException exception) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
    }

    private static Long positive(String input) {
        if (input == null) {
            return null;
        }
        if (input.matches("[0-9]+")) {
            try {
                long value = Long.parseLong(input);
                if (value > 0) {
                    return value;
                }
            } catch (NumberFormatException exception) {
                throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
            }
        }
        throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
    }

    /** 본문 데이터가 없는 읽음 요청의 성공 여부를 반환한다. */
    public record ReadResult(boolean success) {
    }
}
