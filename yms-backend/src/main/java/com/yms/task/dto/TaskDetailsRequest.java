package com.yms.task.dto;

import tools.jackson.databind.JsonNode;

/** 작업 생성과 부분 수정의 입력 필드를 보존한다. */
public record TaskDetailsRequest(JsonNode taskTypeId, JsonNode assigneeProjectMemberId, JsonNode content,
                                 JsonNode startDate, JsonNode endDate, JsonNode workerAmount, JsonNode expectedVersion) {
}
