package com.yms.user.dto;

import java.util.EnumSet;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.user.entity.UserRoleName;
import tools.jackson.databind.JsonNode;

/** PATCH에서 생략한 필드 및 명시적 null 입력을 구분합니다. */
public record ProfilePatchRequest(JsonNode name, JsonNode roles) {

    /** 실제로 변경할 유효한 필드가 하나 이상 있는지 검증합니다. */
    public void requireChanges() {
        if (name == null && roles == null) {
            throw invalid();
        }
    }

    /** 제출한 이름을 앞뒤 공백 제거 후 검증하며 생략하면 null을 반환합니다. */
    public String validatedName() {
        if (name == null) {
            return null;
        }
        if (!name.isString()) {
            throw invalid();
        }
        String value = name.stringValue().trim();
        int length = value.codePointCount(0, value.length());
        if (length < 2 || length > 50) {
            throw invalid();
        }
        return value;
    }

    /** 제출한 전문 역할을 검증하고 중복을 제거하며 생략하면 null을 반환합니다. */
    public EnumSet<UserRoleName> validatedRoles() {
        if (roles == null) {
            return null;
        }
        if (!roles.isArray() || roles.isEmpty()) {
            throw invalid();
        }
        EnumSet<UserRoleName> selected = EnumSet.noneOf(UserRoleName.class);
        for (JsonNode item : roles) {
            if (!item.isString()) {
                throw invalid();
            }
            try {
                selected.add(UserRoleName.valueOf(item.stringValue()));
            } catch (IllegalArgumentException exception) {
                throw invalid();
            }
        }
        return selected;
    }

    private static ApiException invalid() {
        return new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
    }
}
