package com.yms.workspace.dto;

import java.util.Locale;
import java.util.Set;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.user.entity.UserRoleName;

/** 제작팀 멤버 조회에서 사용하는 검증된 검색 조건입니다. */
public record WorkspaceMemberFilter(String status, String keywordPattern, UserRoleName professionalRole,
                                    String workspaceRole, Long workspaceMemberId, long page, int size) {
    private static final Set<String> STATUS = Set.of("ACTIVE", "LEFT", "REMOVED", "ALL");
    private static final Set<String> WORKSPACE_ROLES = Set.of("OWNER", "ADMIN", "MEMBER", "ALL");

    /** 조회 조건의 허용 값과 1부터 시작하는 페이지 범위를 검증합니다. */
    public static WorkspaceMemberFilter parse(String status, String keyword, String professionalRole,
            String workspaceRole, String workspaceMemberId, String page, String size) {
        long requestedPage = page == null ? 1L : positive(page);
        long requestedSize = size == null ? 20L : positive(size);
        if (requestedSize > 100) {
            throw invalidFilter();
        }
        return new WorkspaceMemberFilter(option(status, "ACTIVE", STATUS), pattern(keyword),
                professional(professionalRole), option(workspaceRole, "ALL", WORKSPACE_ROLES),
                workspaceMemberId == null ? null : positive(workspaceMemberId), requestedPage, (int) requestedSize);
    }

    private static String option(String value, String fallback, Set<String> accepted) {
        String actual = value == null ? fallback : value;
        if (!accepted.contains(actual)) {
            throw invalidFilter();
        }
        return "ALL".equals(actual) ? null : actual;
    }

    private static UserRoleName professional(String value) {
        if (value == null || "ALL".equals(value)) {
            return null;
        }
        try {
            return UserRoleName.valueOf(value);
        } catch (IllegalArgumentException invalid) {
            throw invalidFilter();
        }
    }

    private static long positive(String value) {
        try {
            long parsed = Long.parseLong(value);
            if (parsed > 0) {
                return parsed;
            }
        } catch (NumberFormatException invalid) {
            throw invalidFilter();
        }
        throw invalidFilter();
    }

    private static String pattern(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return null;
        }
        String lowered = keyword.trim().toLowerCase(Locale.ROOT);
        return "%" + lowered.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    private static ApiException invalidFilter() {
        return new ApiException(ApiErrorCode.INVALID_FILTER_OPTION);
    }
}
