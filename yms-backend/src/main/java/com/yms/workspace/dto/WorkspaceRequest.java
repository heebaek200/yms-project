package com.yms.workspace.dto;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.validation.ApiInput;
import tools.jackson.databind.JsonNode;

/** 제작팀 등록 및 수정에서 필드 생략과 명시적 null을 구분합니다. */
public record WorkspaceRequest(JsonNode name, JsonNode description) {

    /** 제작팀 수정 시 적어도 한 필드가 제출되어야 합니다. */
    public void requireChanges() {
        if (name == null && description == null) {
            throw invalid();
        }
    }

    /** 생성에 필수인 이름 및 수정 시 제출한 이름을 검증합니다. */
    public String validatedName(boolean required) {
        if (name == null && !required) {
            return null;
        }
        return ApiInput.requiredText(name, 100);
    }

    /** 설명을 검증하고 비어 있는 설명을 null로 정규화합니다. */
    public String validatedDescription() {
        return ApiInput.optionalText(description, 500);
    }

    private static ApiException invalid() {
        return new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
    }
}
