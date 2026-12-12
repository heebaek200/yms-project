package com.yms.user.repository;

import java.util.List;

import com.yms.user.entity.UserRole;
import com.yms.user.entity.UserRoleName;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 사용자별 전문 역할의 기본 저장과 조회를 제공합니다. */
public interface UserRoleRepository extends JpaRepository<UserRole, Long> {
    /** 비활성 기록을 포함해 계정에 등록된 모든 전문 역할을 조회합니다. */
    List<UserRole> findByUserId(long userId);

    /** 현재 활성화된 전문 역할 이름만 조회합니다. */
    @Query("SELECT role.roleName FROM UserRole role WHERE role.userId = :userId AND role.isActive = true")
    List<UserRoleName> findActiveNamesByUserId(@Param("userId") long userId);
}
