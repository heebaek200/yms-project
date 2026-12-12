package com.yms.task.entity;

import com.yms.workspace.entity.Workspace;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;

/** 제작팀별 작업 종류입니다. */
@Entity
@Table(name = "task_types")
public class TaskType {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "task_type_id", nullable = false)
    private Long taskTypeId;

    @Column(name = "workspace_id", nullable = false)
    private Long workspaceId;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "name_key", nullable = false, length = 100, insertable = false, updatable = false)
    private String nameKey;

    @Column(name = "is_active", nullable = false)
    private boolean isActive;

    @Column(name = "created_by")
    private Long createdBy;

    @Column(name = "created_at", nullable = false, columnDefinition = "DATETIME")
    private Instant createdAt;

    @Column(name = "updated_by")
    private Long updatedBy;

    @Column(name = "updated_at", columnDefinition = "DATETIME")
    private Instant updatedAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "workspace_id", insertable = false, updatable = false)
    private Workspace workspace;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected TaskType() {
    }

    /** 제작팀에서 신규 작업에 사용할 수 있는 활성 작업 종류를 등록한다. */
    public static TaskType register(long workspaceId, String name, long userId, Instant now) {
        TaskType taskType = new TaskType();
        taskType.workspaceId = workspaceId;
        taskType.name = name;
        taskType.isActive = true;
        taskType.createdBy = userId;
        taskType.createdAt = now;
        return taskType;
    }

    /** 종류명을 변경하거나 작업 선택 가능 상태를 변경한다. */
    public void changeDetails(String name, boolean active, long userId, Instant now) {
        this.name = name;
        isActive = active;
        updatedBy = userId;
        updatedAt = now;
    }

    /**
     * 작업 종류 ID 값을 반환합니다.
     *
     * @return 작업 종류 ID
     */
    public Long getTaskTypeId() {
        return taskTypeId;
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
     * 가편집 값을 반환합니다.
     *
     * @return 가편집
     */
    public String getName() {
        return name;
    }

    /**
     * DB가 생성한 제작팀 내 작업 종류명 중복 비교 키를 반환합니다.
     *
     * @return 표시명에서 양끝 공백과 영문 대소문자를 정규화한 값
     */
    public String getNameKey() {
        return nameKey;
    }

    /**
     * 신규 작업에서 선택 가능 여부 값을 반환합니다.
     *
     * @return 신규 작업에서 선택 가능 여부
     */
    public boolean isActive() {
        return isActive;
    }

    /**
     * 등록 사용자 값을 반환합니다.
     *
     * @return 등록 사용자
     */
    public Long getCreatedBy() {
        return createdBy;
    }

    /**
     * 등록 시각 값을 반환합니다.
     *
     * @return 등록 시각
     */
    public Instant getCreatedAt() {
        return createdAt;
    }

    /**
     * 수정 사용자 값을 반환합니다.
     *
     * @return 수정 사용자
     */
    public Long getUpdatedBy() {
        return updatedBy;
    }

    /**
     * 수정 시각 값을 반환합니다.
     *
     * @return 수정 시각
     */
    public Instant getUpdatedAt() {
        return updatedAt;
    }

    /**
     * 소속 Workspace 참조를 반환합니다.
     *
     * @return 소속 Workspace
     */
    public Workspace getWorkspace() {
        return workspace;
    }
}
