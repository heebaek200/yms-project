package com.yms.user.dto;

import java.util.List;

import com.yms.user.entity.UserRoleName;

/** 로그인한 사용자의 계정, 전문 역할과 Google 연결 여부를 반환합니다. */
public record ProfileResponse(long userId, String email, String name, List<UserRoleName> roles,
                              boolean googleLinked) {
}
