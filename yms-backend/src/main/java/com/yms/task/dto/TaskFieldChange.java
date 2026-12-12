package com.yms.task.dto;

/** 작업 이력 내부에는 변경된 필드와 전후 값만 저장한다. */
public record TaskFieldChange(String field, String previousValue, String nextValue) {
}
