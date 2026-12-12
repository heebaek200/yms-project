package com.yms.user.service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.auth.service.GoogleIdentityLookupService;
import com.yms.user.dto.ProfileResponse;
import com.yms.user.dto.ProfileUpdateResponse;
import com.yms.user.entity.User;
import com.yms.user.entity.UserRole;
import com.yms.user.entity.UserRoleName;
import com.yms.user.repository.UserRepository;
import com.yms.user.repository.UserRoleRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 현재 사용자 프로필과 전문 역할을 조회하고 일관된 트랜잭션에서 변경합니다. */
@Service
public class UserProfileService {
    private final UserRepository users;
    private final UserRoleRepository userRoles;
    private final GoogleIdentityLookupService google;
    private final Clock clock;

    /** 프로필 저장소, Google 연결 조회와 공통 시계를 받습니다. */
    public UserProfileService(UserRepository users, UserRoleRepository userRoles, GoogleIdentityLookupService google,
            Clock clock) {
        this.users = users;
        this.userRoles = userRoles;
        this.google = google;
        this.clock = clock;
    }

    /** 인증 사용자의 프로필과 Google 연결 여부를 반환합니다. */
    @Transactional(readOnly = true)
    public ProfileResponse read(long userId) {
        User user = requireUser(users.findById(userId));
        return new ProfileResponse(userId, user.getEmail(), user.getName(), activeRoles(userId),
                google.isLinked(userId));
    }

    /** 인증 응답용 프로필 속성과 설정 완료 여부를 반환합니다. */
    @Transactional(readOnly = true)
    public SessionProfile sessionProfile(long userId) {
        User user = requireUser(users.findById(userId));
        return new SessionProfile(userId, user.getEmail(), user.getName(), activeRoles(userId),
                user.getProfileSetupCompletedAt() == null);
    }

    /** 같은 계정의 프로필 쓰기를 직렬화하고 생략된 값을 그대로 유지합니다. */
    @Transactional
    public ProfileUpdateResponse update(long userId, String name, Set<UserRoleName> roles) {
        User user = requireUser(users.findForProfileUpdate(userId));
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        user.updateProfile(name, roles != null, now);
        List<UserRoleName> selected;
        if (roles == null) {
            selected = activeRoles(userId);
        } else {
            EnumSet<UserRoleName> missing = EnumSet.copyOf(roles);
            for (UserRole role : userRoles.findByUserId(userId)) {
                UserRoleName value = role.getRoleName();
                role.updateSelection(roles.contains(value), now);
                missing.remove(value);
            }
            for (UserRoleName newRole : missing) {
                userRoles.save(new UserRole(userId, newRole, now));
            }
            selected = List.copyOf(EnumSet.copyOf(roles));
        }
        return new ProfileUpdateResponse(userId, user.getName(), selected, user.getProfileSetupCompletedAt() == null);
    }

    private static User requireUser(Optional<User> user) {
        return user.orElseThrow(() -> new ApiException(ApiErrorCode.UNAUTHORIZED_SESSION));
    }

    private List<UserRoleName> activeRoles(long userId) {
        EnumSet<UserRoleName> active = EnumSet.noneOf(UserRoleName.class);
        active.addAll(userRoles.findActiveNamesByUserId(userId));
        return List.copyOf(active);
    }

    /** 로그인 응답에 사용하는 계정의 공개 프로필입니다. */
    public record SessionProfile(long userId, String email, String name, List<UserRoleName> roles,
                                 boolean profileSetupRequired) {
    }
}
