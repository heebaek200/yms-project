package com.yms.settlement.entity;

import com.yms.workspace.entity.Workspace;
import com.yms.workspace.entity.WorkspaceMember;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/** 작업자별 정산 헤더입니다. */
@Entity
@Table(name = "settlements")
public class Settlement {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "settlement_id", nullable = false)
    private Long settlementId;

    @Column(name = "workspace_id", nullable = false)
    private Long workspaceId;

    @Column(name = "worker_member_id", nullable = false)
    private Long workerMemberId;

    @Column(name = "period_start", nullable = false)
    private LocalDate periodStart;

    @Column(name = "period_end", nullable = false)
    private LocalDate periodEnd;

    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @Column(name = "total_amount", nullable = false, precision = 15, scale = 2)
    private BigDecimal totalAmount;

    @Version
    @Column(name = "version", nullable = false)
    private Integer version = 1;

    @Column(name = "created_by_member_id", nullable = false)
    private Long createdByMemberId;

    @Column(name = "created_at", nullable = false, columnDefinition = "DATETIME")
    private Instant createdAt;

    @Column(name = "confirmed_by_member_id")
    private Long confirmedByMemberId;

    @Column(name = "confirmed_at", columnDefinition = "DATETIME")
    private Instant confirmedAt;

    @Column(name = "paid_by_member_id")
    private Long paidByMemberId;

    @Column(name = "paid_at", columnDefinition = "DATETIME")
    private Instant paidAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "workspace_id", insertable = false, updatable = false)
    private Workspace workspace;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "worker_member_id", insertable = false, updatable = false)
    private WorkspaceMember workerMember;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by_member_id", insertable = false, updatable = false)
    private WorkspaceMember createdByMember;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "confirmed_by_member_id", insertable = false, updatable = false)
    private WorkspaceMember confirmedByMember;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "paid_by_member_id", insertable = false, updatable = false)
    private WorkspaceMember paidByMember;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected Settlement() {
    }

    /** 검증된 지급 후보 합계로 작업자의 초안을 연다. */
    public static Settlement draft(long workspaceId, long workerMemberId, LocalDate periodStart, LocalDate periodEnd,
            BigDecimal total, long actorMemberId, Instant now) {
        Settlement settlement = new Settlement();
        settlement.workspaceId = workspaceId;
        settlement.workerMemberId = workerMemberId;
        settlement.periodStart = periodStart;
        settlement.periodEnd = periodEnd;
        settlement.status = "DRAFT";
        settlement.totalAmount = total;
        settlement.createdByMemberId = actorMemberId;
        settlement.createdAt = now;
        return settlement;
    }

    /** 초안 후보 다시 집계 후 확인된 합계를 반영한다. */
    public void recalculate(BigDecimal total) {
        totalAmount = total;
    }

    /** 확정 주체와 시각을 기록하고 정산을 확정 상태로 옮긴다. */
    public void confirm(long actorMemberId, Instant now) {
        status = "CONFIRMED";
        confirmedByMemberId = actorMemberId;
        confirmedAt = now;
    }

    /** 실제 이체와 별개로 지급을 완료한 주체와 시각을 기록한다. */
    public void markPaid(long actorMemberId, Instant now) {
        status = "PAID";
        paidByMemberId = actorMemberId;
        paidAt = now;
    }

    /**
     * Settlement ID 값을 반환합니다.
     *
     * @return Settlement ID
     */
    public Long getSettlementId() {
        return settlementId;
    }

    /**
     * 소속 Workspace 값을 반환합니다.
     *
     * @return 소속 Workspace
     */
    public Long getWorkspaceId() {
        return workspaceId;
    }

    /**
     * 정산 대상 작업자 값을 반환합니다.
     *
     * @return 정산 대상 작업자
     */
    public Long getWorkerMemberId() {
        return workerMemberId;
    }

    /**
     * 정산 시작일 값을 반환합니다.
     *
     * @return 정산 시작일
     */
    public LocalDate getPeriodStart() {
        return periodStart;
    }

    /**
     * 정산 종료일 값을 반환합니다.
     *
     * @return 정산 종료일
     */
    public LocalDate getPeriodEnd() {
        return periodEnd;
    }

    /**
     * DRAFT / CONFIRMED / PAID 값을 반환합니다.
     *
     * @return DRAFT / CONFIRMED / PAID
     */
    public String getStatus() {
        return status;
    }

    /**
     * 정산 총액 값을 반환합니다.
     *
     * @return 정산 총액
     */
    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    /**
     * 정산 헤더 버전 값을 반환합니다.
     *
     * @return 정산 헤더 버전
     */
    public Integer getVersion() {
        return version;
    }

    /**
     * DRAFT 생성 사용자 값을 반환합니다.
     *
     * @return DRAFT 생성 사용자
     */
    public Long getCreatedByMemberId() {
        return createdByMemberId;
    }

    /**
     * 정산 생성 시각 값을 반환합니다.
     *
     * @return 정산 생성 시각
     */
    public Instant getCreatedAt() {
        return createdAt;
    }

    /**
     * 확정 사용자 값을 반환합니다.
     *
     * @return 확정 사용자
     */
    public Long getConfirmedByMemberId() {
        return confirmedByMemberId;
    }

    /**
     * 확정 시각 값을 반환합니다.
     *
     * @return 확정 시각
     */
    public Instant getConfirmedAt() {
        return confirmedAt;
    }

    /**
     * 지급 완료 처리 사용자 값을 반환합니다.
     *
     * @return 지급 완료 처리 사용자
     */
    public Long getPaidByMemberId() {
        return paidByMemberId;
    }

    /**
     * 지급 완료 시각 값을 반환합니다.
     *
     * @return 지급 완료 시각
     */
    public Instant getPaidAt() {
        return paidAt;
    }

    /**
     * 소속 Workspace 참조를 반환합니다.
     *
     * @return 소속 Workspace
     */
    public Workspace getWorkspace() {
        return workspace;
    }

    /**
     * 정산 대상 작업자 참조를 반환합니다.
     *
     * @return 정산 대상 작업자
     */
    public WorkspaceMember getWorkerMember() {
        return workerMember;
    }

    /**
     * DRAFT 생성 사용자 참조를 반환합니다.
     *
     * @return DRAFT 생성 사용자
     */
    public WorkspaceMember getCreatedByMember() {
        return createdByMember;
    }

    /**
     * 확정 사용자 참조를 반환합니다.
     *
     * @return 확정 사용자 또는 연결되지 않은 경우 null
     */
    public WorkspaceMember getConfirmedByMember() {
        return confirmedByMember;
    }

    /**
     * 지급 완료 처리 사용자 참조를 반환합니다.
     *
     * @return 지급 완료 처리 사용자 또는 연결되지 않은 경우 null
     */
    public WorkspaceMember getPaidByMember() {
        return paidByMember;
    }
}
