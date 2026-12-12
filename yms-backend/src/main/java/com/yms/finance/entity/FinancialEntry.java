package com.yms.finance.entity;

import java.time.Instant;

/** 비용과 수익이 공통으로 제공하는 기록 변경과 무효 처리 계약이다. */
public interface FinancialEntry {
    /** 현재 저장 유형에서 사용하는 기본키를 반환한다. */
    Long id();

    /** API에서 수정할 수 있는 발생 정보를 반환한다. */
    FinancialEntryValues values();

    /** 현재 귀속 프로젝트 ID를 반환한다. */
    Long getProjectId();

    /** 장부 항목의 현재 상태를 반환한다. */
    String getStatus();

    /** 낙관적 잠금에 사용하는 버전을 반환한다. */
    Long getVersion();

    /** 발생 정보에 실제 변경이 있을 때만 수정 행위자를 기록한다. */
    void edit(FinancialEntryValues value, long memberId, Instant now);

    /** 기존 금액과 귀속을 보존하면서 무효화 일시와 행위자를 기록한다. */
    void markVoided(long memberId, Instant now);
}
