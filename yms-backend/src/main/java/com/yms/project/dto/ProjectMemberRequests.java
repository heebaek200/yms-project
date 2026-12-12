package com.yms.project.dto;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import tools.jackson.databind.JsonNode;

/** 프로젝트 참여 및 소유권 변경 요청의 입력 형식입니다. */
public final class ProjectMemberRequests {
    private ProjectMemberRequests() {
    }

    /** 제작팀 멤버 여러 명을 같은 권한으로 추가합니다. */
    public record Add(JsonNode workspaceMemberIds, @NotNull @Pattern(regexp = "EDIT|VIEW") String permissionLevel) {

        /** 요청 순서를 유지하는 중복 없는 양의 정수 ID 배열을 반환합니다. */
        public List<Long> validatedMemberIds() {
            if (workspaceMemberIds == null || !workspaceMemberIds.isArray() || workspaceMemberIds.isEmpty()) {
                throw invalid();
            }
            Set<Long> ids = new LinkedHashSet<>();
            for (JsonNode node : workspaceMemberIds) {
                if (!ids.add(number(node, 1))) {
                    throw invalid();
                }
            }
            return List.copyOf(ids);
        }
    }

    /** 프로젝트 참여자 한 명에게 부여할 권한입니다. */
    public record Permission(@NotNull @Pattern(regexp = "EDIT|VIEW") String permissionLevel) {
    }

    /** 신규 소유자와 요청 시점의 프로젝트 버전을 전달합니다. */
    public record Transfer(JsonNode newOwnerProjectMemberId, JsonNode expectedVersion) {

        /** 새 소유자로 지정한 프로젝트 참여자 ID를 검증합니다. */
        public long validatedMemberId() {
            return number(newOwnerProjectMemberId, 1);
        }

        /** 영 이상의 버전을 검증합니다. */
        public long validatedVersion() {
            return number(expectedVersion, 0);
        }
    }

    private static long number(JsonNode node, long minimum) {
        if (node == null || !node.isIntegralNumber() || !node.canConvertToLong() || node.longValue() < minimum) {
            throw invalid();
        }
        return node.longValue();
    }

    private static ApiException invalid() {
        return new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
    }
}
