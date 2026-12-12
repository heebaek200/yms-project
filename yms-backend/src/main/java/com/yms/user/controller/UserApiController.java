package com.yms.user.controller;

import com.yms._core.response.ApiResponse;
import com.yms._core.security.YmsPrincipal;
import com.yms.user.dto.ProfilePatchRequest;
import com.yms.user.dto.ProfileResponse;
import com.yms.user.dto.ProfileUpdateResponse;
import com.yms.user.service.UserProfileService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 인증한 사용자가 자신의 프로필을 조회하고 수정하는 API입니다. */
@RestController
@RequestMapping("/api/users/me/profile")
public class UserApiController {
    private final UserProfileService profiles;

    /** 프로필 업무를 처리하는 서비스를 받습니다. */
    public UserApiController(UserProfileService profiles) {
        this.profiles = profiles;
    }

    /** 인증한 사용자의 프로필만 조회합니다. */
    @GetMapping
    public ApiResponse<ProfileResponse> getProfile(@AuthenticationPrincipal YmsPrincipal principal) {
        return ApiResponse.success(profiles.read(principal.userId()));
    }

    /** 유효한 이름과 전문 역할 중 요청에 포함된 필드를 변경합니다. */
    @PatchMapping
    public ApiResponse<ProfileUpdateResponse> updateProfile(@AuthenticationPrincipal YmsPrincipal principal,
            @RequestBody ProfilePatchRequest request) {
        request.requireChanges();
        return ApiResponse.success(profiles.update(principal.userId(), request.validatedName(), request.validatedRoles()));
    }
}
