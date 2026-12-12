package com.yms.task.dto;

/** 작업 종류의 표시 이름과 신규 작업 선택 가능 여부를 반환한다. */
public record TaskTypeResponse(long taskTypeId, String name, boolean active) {
}
