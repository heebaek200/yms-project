package com.yms.user.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 사용자별 전문 역할입니다. */
@Entity
@Table(name = "user_roles")
public class UserRole {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "user_role_id", nullable = false)
    private Long userRoleId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "role_name", nullable = false, length = 30)
    private UserRoleName roleName;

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
    @JoinColumn(name = "user_id", insertable = false, updatable = false)
    private User user;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected UserRole() {
    }

    /** 사용자가 새로 선택한 전문 역할을 활성 상태로 등록합니다. */
    public UserRole(long userId, UserRoleName roleName, Instant now) {
        this.userId = userId;
        this.roleName = roleName;
        isActive = true;
        createdBy = userId;
        createdAt = now;
    }

    /** 기존 전문 역할의 활성 여부가 달라진 경우에만 감사 정보를 갱신합니다. */
    public void updateSelection(boolean selected, Instant now) {
        if (isActive != selected) {
            isActive = selected;
            updatedBy = userId;
            updatedAt = now;
        }
    }

    /**
     * 역할 매핑 ID 값을 반환합니다.
     *
     * @return 역할 매핑 ID
     */
    public Long getUserRoleId() {
        return userRoleId;
    }

    /**
     * 사용자 값을 반환합니다.
     *
     * @return 사용자
     */
    public Long getUserId() {
        return userId;
    }

    /**
     * CREATOR / PLANNER / WRITER / VIDEOGRAPHER / EDITOR / THUMBNAILER 값을 반환합니다.
     *
     * @return CREATOR / PLANNER / WRITER / VIDEOGRAPHER / EDITOR / THUMBNAILER
     */
    public UserRoleName getRoleName() {
        return roleName;
    }

    /**
     * 현재 사용 여부 값을 반환합니다.
     *
     * @return 현재 사용 여부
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
     * 사용자 참조를 반환합니다.
     *
     * @return 사용자
     */
    public User getUser() {
        return user;
    }
}
