package com.yms.settlement.repository;

import com.yms.settlement.entity.Settlement;
import org.springframework.data.jpa.repository.JpaRepository;

/** 작업자별 정산 헤더의 기본 저장과 조회를 제공합니다. */
public interface SettlementRepository extends JpaRepository<Settlement, Long> {
}
