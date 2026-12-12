package com.yms.task.dto;

import java.time.LocalDate;

/** 저장한 작업과 마감일 및 프로젝트 완료에 관한 안내를 반환한다. */
public record TaskMutationResponse(TaskResponse task, boolean dueDateWarning, LocalDate projectDueDate,
                                   boolean suggestProjectUpload) {
}
