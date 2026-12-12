package com.yms.finance.repository;

import com.yms.finance.entity.Expense;
import org.springframework.data.jpa.repository.JpaRepository;

/** 직접 귀속 대상을 가진 실제 제작 비용의 기본 저장과 조회를 제공합니다. */
public interface ExpenseRepository extends JpaRepository<Expense, Long> {
}
