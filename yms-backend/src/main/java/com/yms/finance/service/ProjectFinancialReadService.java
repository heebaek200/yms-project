package com.yms.finance.service;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 이미 인가된 프로젝트의 지급 예정액과 직접 비용·수익을 집계합니다. */
@Service
public class ProjectFinancialReadService {
    private final EntityManager entities;

    /** 금액을 JPQL 집계로 조회하는 영속성 컨텍스트를 받습니다. */
    public ProjectFinancialReadService(EntityManager entities) {
        this.entities = entities;
    }

    /** 조회 범위의 프로젝트별 작업 지급 예정액과 직접 Expense·Revenue를 반환합니다. */
    @Transactional(readOnly = true)
    public Map<Long, ProjectAmounts> totals(Collection<Long> projectIds) {
        if (projectIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, BigDecimal> workers = sums("""
                SELECT t.projectId, SUM(t.workerAmount) FROM ProjectTask t
                WHERE t.projectId IN :ids AND t.deletedAt IS NULL GROUP BY t.projectId
                """, projectIds);
        Map<Long, BigDecimal> expenses = sums("""
                SELECT e.projectId, SUM(e.amount) FROM Expense e
                WHERE e.projectId IN :ids AND e.scopeType = 'PROJECT' AND e.status = 'ACTIVE'
                GROUP BY e.projectId
                """, projectIds);
        Map<Long, BigDecimal> revenues = sums("""
                SELECT r.projectId, SUM(r.amount) FROM Revenue r
                WHERE r.projectId IN :ids AND r.scopeType = 'PROJECT' AND r.status = 'ACTIVE'
                GROUP BY r.projectId
                """, projectIds);
        Map<Long, ProjectAmounts> amounts = new HashMap<>();
        for (Long id : projectIds) {
            amounts.put(id, new ProjectAmounts(workers.getOrDefault(id, BigDecimal.ZERO),
                    expenses.getOrDefault(id, BigDecimal.ZERO), revenues.getOrDefault(id, BigDecimal.ZERO)));
        }
        return Map.copyOf(amounts);
    }

    private Map<Long, BigDecimal> sums(String statement, Collection<Long> ids) {
        Map<Long, BigDecimal> result = new HashMap<>();
        for (Object[] row : entities.createQuery(statement, Object[].class)
                .setParameter("ids", ids).getResultList()) {
            if (row[1] != null) {
                result.put((Long) row[0], (BigDecimal) row[1]);
            }
        }
        return result;
    }

    /** 프로젝트에 직접 귀속하는 각 금액과 지급 예정액입니다. */
    public record ProjectAmounts(BigDecimal workerAmount, BigDecimal directExpenseAmount,
                                 BigDecimal directRevenueAmount) {

        /** 집계 대상이 없는 프로젝트의 기본 금액을 반환합니다. */
        public static ProjectAmounts empty() {
            return new ProjectAmounts(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        }
    }
}
