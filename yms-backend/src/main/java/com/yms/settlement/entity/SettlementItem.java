package com.yms.settlement.entity;

import com.yms.task.entity.ProjectTask;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;

/** 정산 대상 작업과 금액 스냅샷입니다. */
@Entity
@Table(name = "settlement_items")
public class SettlementItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "settlement_item_id", nullable = false)
    private Long settlementItemId;

    @Column(name = "settlement_id", nullable = false)
    private Long settlementId;

    @Column(name = "project_task_id", nullable = false)
    private Long projectTaskId;

    @Column(name = "amount_snapshot", nullable = false, precision = 15, scale = 2)
    private BigDecimal amountSnapshot;

    @Column(name = "project_title_snapshot", length = 150)
    private String projectTitleSnapshot;

    @Column(name = "task_type_name_snapshot", length = 100)
    private String taskTypeNameSnapshot;

    @Column(name = "completed_at_snapshot", nullable = false, columnDefinition = "DATETIME")
    private Instant completedAtSnapshot;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "settlement_id", insertable = false, updatable = false)
    private Settlement settlement;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "project_task_id", insertable = false, updatable = false)
    private ProjectTask projectTask;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected SettlementItem() {
    }

    /**
     * Settlement Item ID 값을 반환합니다.
     *
     * @return Settlement Item ID
     */
    public Long getSettlementItemId() {
        return settlementItemId;
    }

    /**
     * Settlement Header 값을 반환합니다.
     *
     * @return Settlement Header
     */
    public Long getSettlementId() {
        return settlementId;
    }

    /**
     * 정산 대상 Task 값을 반환합니다.
     *
     * @return 정산 대상 Task
     */
    public Long getProjectTaskId() {
        return projectTaskId;
    }

    /**
     * 확정 시점 지급 금액 스냅샷 값을 반환합니다.
     *
     * @return 확정 시점 지급 금액 스냅샷
     */
    public BigDecimal getAmountSnapshot() {
        return amountSnapshot;
    }

    /**
     * 확정 시점 프로젝트 제목 값을 반환합니다.
     *
     * @return 확정 시점 프로젝트 제목
     */
    public String getProjectTitleSnapshot() {
        return projectTitleSnapshot;
    }

    /**
     * 확정 시점 작업 종류명 값을 반환합니다.
     *
     * @return 확정 시점 작업 종류명
     */
    public String getTaskTypeNameSnapshot() {
        return taskTypeNameSnapshot;
    }

    /**
     * 초안 계산 또는 확정 시점 작업 완료 일시 값을 반환합니다.
     *
     * @return 초안 계산 또는 확정 시점 작업 완료 일시
     */
    public Instant getCompletedAtSnapshot() {
        return completedAtSnapshot;
    }

    /**
     * Settlement Header 참조를 반환합니다.
     *
     * @return Settlement Header
     */
    public Settlement getSettlement() {
        return settlement;
    }

    /**
     * 정산 대상 Task 참조를 반환합니다.
     *
     * @return 정산 대상 Task
     */
    public ProjectTask getProjectTask() {
        return projectTask;
    }
}
