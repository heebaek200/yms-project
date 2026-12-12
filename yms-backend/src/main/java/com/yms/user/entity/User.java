package com.yms.user.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** 소유 확인을 마친 사용자 계정입니다. */
@Entity
@Table(name = "users")
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "email", nullable = false, length = 255)
    private String email;

    @Column(name = "password_hash", length = 255)
    private String passwordHash;

    @Column(name = "name", nullable = false, length = 50)
    private String name;

    @Column(name = "profile_setup_completed_at", columnDefinition = "DATETIME")
    private Instant profileSetupCompletedAt;

    @Column(name = "created_by")
    private Long createdBy;

    @Column(name = "created_at", nullable = false, columnDefinition = "DATETIME")
    private Instant createdAt;

    @Column(name = "updated_by")
    private Long updatedBy;

    @Column(name = "updated_at", columnDefinition = "DATETIME")
    private Instant updatedAt;

    /** JPA가 저장된 상태를 복원할 때 사용합니다. */
    protected User() {
    }

    /**
     * 이메일 소유 확인을 완료한 사용자 계정을 생성합니다.
     *
     * @param email 정규화한 로그인 이메일
     * @param passwordHash 단방향 비밀번호 해시
     * @param name 이름 / 닉네임
     * @param createdAt 등록 시각
     */
    public User(String email, String passwordHash, String name, Instant createdAt) {
        this.email = email;
        this.passwordHash = passwordHash;
        this.name = name;
        this.createdAt = createdAt;
    }

    /**
     * 사용자가 제출한 프로필 변경을 적용하고 최초 역할 등록 시각을 보존합니다.
     *
     * @param nextName 제출한 이름. 생략하면 현재 이름을 유지합니다.
     * @param rolesProvided 전문 역할이 요청에 포함됐는지 여부
     * @param now 변경 시각
     */
    public void updateProfile(String nextName, boolean rolesProvided, Instant now) {
        if (nextName != null) {
            name = nextName;
        }
        if (rolesProvided && profileSetupCompletedAt == null) {
            profileSetupCompletedAt = now;
        }
        updatedBy = userId;
        updatedAt = now;
    }

    /**
     * 사용자 ID 값을 반환합니다.
     *
     * @return 사용자 ID
     */
    public Long getUserId() {
        return userId;
    }

    /**
     * 정규화한 로그인 이메일 값을 반환합니다.
     *
     * @return 정규화한 로그인 이메일
     */
    public String getEmail() {
        return email;
    }

    /**
     * 단방향 비밀번호 해시 값을 반환합니다.
     *
     * @return 단방향 비밀번호 해시
     */
    public String getPasswordHash() {
        return passwordHash;
    }

    /**
     * 이름 / 닉네임 값을 반환합니다.
     *
     * @return 이름 / 닉네임
     */
    public String getName() {
        return name;
    }

    /**
     * 최초 프로필 설정 완료 시각 값을 반환합니다.
     *
     * @return 최초 프로필 설정 완료 시각
     */
    public Instant getProfileSetupCompletedAt() {
        return profileSetupCompletedAt;
    }

    /**
     * 등록 사용자 ID 값을 반환합니다.
     *
     * @return 등록 사용자 ID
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
     * 마지막 수정 사용자 ID 값을 반환합니다.
     *
     * @return 마지막 수정 사용자 ID
     */
    public Long getUpdatedBy() {
        return updatedBy;
    }

    /**
     * 마지막 수정 시각 값을 반환합니다.
     *
     * @return 마지막 수정 시각
     */
    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
