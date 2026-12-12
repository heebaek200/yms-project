package com.yms.user.dto;

import java.util.List;

import com.yms.user.entity.UserRoleName;

/** 프로필 수정 결과와 최초 전문 역할 등록 완료 여부를 반환합니다. */
public record ProfileUpdateResponse(long userId, String name, List<UserRoleName> roles,
                                    boolean profileSetupRequired) {
}
