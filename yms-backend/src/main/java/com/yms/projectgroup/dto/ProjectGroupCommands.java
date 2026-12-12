package com.yms.projectgroup.dto;

import java.time.LocalDate;
import java.util.Map;

/** 검증된 그룹 변경을 트랜잭션 경계로 전달합니다. */
public final class ProjectGroupCommands {
    private ProjectGroupCommands() {
    }

    /** 그룹 목록의 날짜 범위와 필터를 담습니다. */
    public record Filter(String status, LocalDate start, LocalDate end, String keyword, long page, int size) {
    }

    /** 신규 그룹과 함께 연결할 프로젝트의 버전입니다. */
    public record Create(String name, String description, LocalDate start, LocalDate end, Map<Long, Long> projects) {
    }

    /** null로 지울 수 있는 그룹 설정과 생략한 필드를 구분합니다. */
    public record Edit(String name, String description, boolean descriptionProvided, LocalDate start,
            boolean startProvided, LocalDate end, boolean endProvided, String status) {
    }
}
