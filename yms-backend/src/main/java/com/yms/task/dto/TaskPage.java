package com.yms.task.dto;

import java.util.List;

/** 작업 목록과 직접 이동 처리 여부를 반환한다. */
public record TaskPage(List<TaskResponse> items, long page, int pageSize, long totalCount, long totalPages,
                       boolean filtersOverridden, boolean anchorMatched) {
}
