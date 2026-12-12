package com.yms.workspace.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** 업무를 수행하는 제작팀입니다. */
@Entity
@Table(name = "workspaces")
public class Workspace {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "workspace_id", nullable = false)
    private Long workspaceId;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "description", length = 500)
    private String description;

    @Column(name = "is_deleted", nullable = false)
    private boolean isDeleted;

    @Column(name = "created_by")
    private Long createdBy;

    @Column(name = "created_at", nullable = false, columnDefinition = "DATETIME")
    private Instant createdAt;

    @Column(name = "updated_by")
    private Long updatedBy;

    @Column(name = "updated_at", columnDefinition = "DATETIME")
    private Instant updatedAt;

    @Column(name = "deleted_by")
    private Long deletedBy;

    @Column(name = "deleted_at", columnDefinition = "DATETIME")
    private Instant deletedAt;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected Workspace() {
    }

    /** 활성 제작팀을 처음 개설합니다. */
    public Workspace(String name, String description, long actorUserId, Instant now) {
        this.name = name;
        this.description = description;
        createdBy = actorUserId;
        createdAt = now;
    }

    /** 제출한 이름과 설명만 변경하고 수정자를 기록합니다. */
    public void edit(String nextName, boolean descriptionProvided, String nextDescription, long actorUserId,
            Instant now) {
        if (nextName != null) {
            name = nextName;
        }
        if (descriptionProvided) {
            description = nextDescription;
        }
        updatedBy = actorUserId;
        updatedAt = now;
    }

    /**
     * Workspace ID 값을 반환합니다.
     *
     * @return Workspace ID
     */
    public Long getWorkspaceId() {
        return workspaceId;
    }

    /**
     * Workspace명 값을 반환합니다.
     *
     * @return Workspace명
     */
    public String getName() {
        return name;
    }

    /**
     * 설명 값을 반환합니다.
     *
     * @return 설명
     */
    public String getDescription() {
        return description;
    }

    /**
     * 논리 삭제 여부 값을 반환합니다.
     *
     * @return 논리 삭제 여부
     */
    public boolean isDeleted() {
        return isDeleted;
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
     * 삭제 사용자 값을 반환합니다.
     *
     * @return 삭제 사용자
     */
    public Long getDeletedBy() {
        return deletedBy;
    }

    /**
     * 삭제 시각 값을 반환합니다.
     *
     * @return 삭제 시각
     */
    public Instant getDeletedAt() {
        return deletedAt;
    }
}
