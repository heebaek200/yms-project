package com.yms.finance.entity;

import com.yms.channel.entity.Channel;
import com.yms.project.entity.VideoProject;
import com.yms.projectgroup.entity.ProjectGroup;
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
import java.util.Objects;

/** 직접 귀속 대상을 가진 실제 수익입니다. */
@Entity
@Table(name = "revenues")
public class Revenue implements FinancialEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "revenue_id", nullable = false)
    private Long revenueId;

    @Column(name = "workspace_id", nullable = false)
    private Long workspaceId;

    @Column(name = "scope_type", nullable = false, length = 20)
    private String scopeType;

    @Column(name = "channel_id")
    private Long channelId;

    @Column(name = "project_group_id")
    private Long projectGroupId;

    @Column(name = "project_id")
    private Long projectId;

    @Column(name = "revenue_type", nullable = false, length = 50)
    private String revenueType;

    @Column(name = "amount", nullable = false, precision = 15, scale = 2)
    private BigDecimal amount;

    @Column(name = "occurred_on", nullable = false)
    private LocalDate occurredOn;

    @Column(name = "memo", length = 500)
    private String memo;

    @Column(name = "recorded_by_member_id", nullable = false)
    private Long recordedByMemberId;

    @Column(name = "recorded_at", nullable = false, columnDefinition = "DATETIME")
    private Instant recordedAt;

    @Column(name = "updated_by_member_id")
    private Long updatedByMemberId;

    @Column(name = "updated_at", columnDefinition = "DATETIME")
    private Instant updatedAt;

    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "voided_by_member_id")
    private Long voidedByMemberId;

    @Column(name = "voided_at", columnDefinition = "DATETIME")
    private Instant voidedAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "workspace_id", insertable = false, updatable = false)
    private Workspace workspace;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "channel_id", insertable = false, updatable = false)
    private Channel channel;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "project_group_id", insertable = false, updatable = false)
    private ProjectGroup projectGroup;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "project_id", insertable = false, updatable = false)
    private VideoProject project;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "recorded_by_member_id", insertable = false, updatable = false)
    private WorkspaceMember recordedByMember;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "updated_by_member_id", insertable = false, updatable = false)
    private WorkspaceMember updatedByMember;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "voided_by_member_id", insertable = false, updatable = false)
    private WorkspaceMember voidedByMember;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected Revenue() {
    }

    /** 기록한 관리자와 발생 정보를 가진 유효한 항목을 등록한다. */
    public Revenue(long workspaceId, long memberId, FinancialEntryValues value, Instant now) {
        this.workspaceId = workspaceId;
        this.recordedByMemberId = memberId;
        this.recordedAt = now;
        this.status = "ACTIVE";
        apply(value);
    }

    /** 장부 항목의 기본키를 반환한다. */
    @Override
    public Long id() {
        return revenueId;
    }

    /** 귀속과 금액을 포함한 수정 가능 정보를 반환한다. */
    @Override
    public FinancialEntryValues values() {
        return new FinancialEntryValues(scopeType, channelId, projectGroupId, projectId, revenueType, amount,
                occurredOn, memo);
    }

    /** 정보가 변경된 경우 새 값과 수정 행위자를 함께 보존한다. */
    @Override
    public void edit(FinancialEntryValues value, long memberId, Instant now) {
        if (!Objects.equals(values(), value)) {
            apply(value);
            updatedByMemberId = memberId;
            updatedAt = now;
        }
    }

    /** 현재 귀속과 금액을 보존하면서 무효화 감사 정보를 기록한다. */
    @Override
    public void markVoided(long memberId, Instant now) {
        status = "VOIDED";
        voidedByMemberId = memberId;
        voidedAt = now;
    }

    private void apply(FinancialEntryValues value) {
        scopeType = value.scopeType();
        channelId = value.channelId();
        projectGroupId = value.projectGroupId();
        projectId = value.projectId();
        revenueType = value.entryType();
        amount = value.amount();
        occurredOn = value.occurredOn();
        memo = value.memo();
    }

    /**
     * Revenue ID 값을 반환합니다.
     *
     * @return Revenue ID
     */
    public Long getRevenueId() {
        return revenueId;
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
     * WORKSPACE / CHANNEL / PROJECT_GROUP / PROJECT 값을 반환합니다.
     *
     * @return WORKSPACE / CHANNEL / PROJECT_GROUP / PROJECT
     */
    public String getScopeType() {
        return scopeType;
    }

    /**
     * Channel 직접 귀속 시 사용 값을 반환합니다.
     *
     * @return Channel 직접 귀속 시 사용
     */
    public Long getChannelId() {
        return channelId;
    }

    /**
     * ProjectGroup 직접 귀속 시 사용 값을 반환합니다.
     *
     * @return ProjectGroup 직접 귀속 시 사용
     */
    public Long getProjectGroupId() {
        return projectGroupId;
    }

    /**
     * Project 직접 귀속 시 사용 값을 반환합니다.
     *
     * @return Project 직접 귀속 시 사용
     */
    public Long getProjectId() {
        return projectId;
    }

    /**
     * YOUTUBE_PLATFORM / SPONSORSHIP / AFFILIATE / MERCHANDISE / MEMBERSHIP / OTHER 값을 반환합니다.
     *
     * @return YOUTUBE_PLATFORM / SPONSORSHIP / AFFILIATE / MERCHANDISE / MEMBERSHIP / OTHER
     */
    public String getRevenueType() {
        return revenueType;
    }

    /**
     * 실제 수익 값을 반환합니다.
     *
     * @return 실제 수익
     */
    public BigDecimal getAmount() {
        return amount;
    }

    /**
     * 수익 발생일 또는 정산 기준일 값을 반환합니다.
     *
     * @return 수익 발생일 또는 정산 기준일
     */
    public LocalDate getOccurredOn() {
        return occurredOn;
    }

    /**
     * 메모 값을 반환합니다.
     *
     * @return 메모
     */
    public String getMemo() {
        return memo;
    }

    /**
     * 최초 입력자 값을 반환합니다.
     *
     * @return 최초 입력자
     */
    public Long getRecordedByMemberId() {
        return recordedByMemberId;
    }

    /**
     * 최초 입력 시각 값을 반환합니다.
     *
     * @return 최초 입력 시각
     */
    public Instant getRecordedAt() {
        return recordedAt;
    }

    /**
     * 마지막 수정자 값을 반환합니다.
     *
     * @return 마지막 수정자
     */
    public Long getUpdatedByMemberId() {
        return updatedByMemberId;
    }

    /**
     * 마지막 수정 시각 값을 반환합니다.
     *
     * @return 마지막 수정 시각
     */
    public Instant getUpdatedAt() {
        return updatedAt;
    }

    /**
     * ACTIVE / VOIDED 값을 반환합니다.
     *
     * @return ACTIVE / VOIDED
     */
    public String getStatus() {
        return status;
    }

    /**
     * 낙관적 잠금 버전 값을 반환합니다.
     *
     * @return 낙관적 잠금 버전
     */
    public Long getVersion() {
        return version;
    }

    /**
     * 무효 처리 사용자 값을 반환합니다.
     *
     * @return 무효 처리 사용자
     */
    public Long getVoidedByMemberId() {
        return voidedByMemberId;
    }

    /**
     * 무효 처리 시각 값을 반환합니다.
     *
     * @return 무효 처리 시각
     */
    public Instant getVoidedAt() {
        return voidedAt;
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
     * Channel 직접 귀속 시 사용 참조를 반환합니다.
     *
     * @return Channel 직접 귀속 시 사용 또는 연결되지 않은 경우 null
     */
    public Channel getChannel() {
        return channel;
    }

    /**
     * ProjectGroup 직접 귀속 시 사용 참조를 반환합니다.
     *
     * @return ProjectGroup 직접 귀속 시 사용 또는 연결되지 않은 경우 null
     */
    public ProjectGroup getProjectGroup() {
        return projectGroup;
    }

    /**
     * Project 직접 귀속 시 사용 참조를 반환합니다.
     *
     * @return Project 직접 귀속 시 사용 또는 연결되지 않은 경우 null
     */
    public VideoProject getProject() {
        return project;
    }

    /**
     * 최초 입력자 참조를 반환합니다.
     *
     * @return 최초 입력자
     */
    public WorkspaceMember getRecordedByMember() {
        return recordedByMember;
    }

    /**
     * 마지막 수정자 참조를 반환합니다.
     *
     * @return 마지막 수정자 또는 연결되지 않은 경우 null
     */
    public WorkspaceMember getUpdatedByMember() {
        return updatedByMember;
    }

    /**
     * 무효 처리 사용자 참조를 반환합니다.
     *
     * @return 무효 처리 사용자 또는 연결되지 않은 경우 null
     */
    public WorkspaceMember getVoidedByMember() {
        return voidedByMember;
    }
}
