package com.yms.task.dto;

import tools.jackson.databind.JsonNode;

/** 삭제와 복원 요청에 사용한 작업 버전을 입력받는다. */
public record TaskVersionRequest(JsonNode expectedVersion) {
}
