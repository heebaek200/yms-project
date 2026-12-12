package com.yms.task.dto;

import tools.jackson.databind.JsonNode;

/** 작업 상태, 반려 사유와 요청자가 읽은 버전을 입력받는다. */
public record TaskStatusRequest(JsonNode status, JsonNode rejectionReason, JsonNode expectedVersion) {
}
