package com.yms.settlement.repository;

import java.util.Optional;

import com.yms.settlement.entity.Settlement;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 작업자별 정산 헤더의 기본 저장과 조회를 제공합니다. */
public interface SettlementRepository extends JpaRepository<Settlement, Long> {
    /** 작업자 행 잠금에 필요한 ID만 제작팀 범위에서 미리 조회한다. */
    @Query("""
            SELECT header.workerMemberId FROM Settlement header
            WHERE header.workspaceId = :workspaceId AND header.settlementId = :settlementId
            """)
    Optional<Long> workerFor(@Param("workspaceId") long workspaceId, @Param("settlementId") long settlementId);

    /** 작업자 행을 먼저 잠근 트랜잭션에서 현재 정산을 잠근다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT header FROM Settlement header
            WHERE header.workspaceId = :workspaceId AND header.settlementId = :settlementId
            """)
    Optional<Settlement> findForWrite(@Param("workspaceId") long workspaceId, @Param("settlementId") long settlementId);
}
