package com.yms.settlement.repository;

import com.yms.settlement.entity.SettlementItem;
import org.springframework.data.jpa.repository.JpaRepository;

/** 정산 대상 작업과 금액 스냅샷의 기본 저장과 조회를 제공합니다. */
public interface SettlementItemRepository extends JpaRepository<SettlementItem, Long> {
}
