package com.yms.workspace.dto;

import com.yms.auth.dto.AuthTextDeserializer;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.annotation.JsonDeserialize;

/** 신규 제작팀 초대의 수신 주소를 받습니다. */
public record InvitationCreateRequest(
        @JsonDeserialize(using = AuthTextDeserializer.class) @NotBlank @Email @Size(max = 255) String email) {
    /** 형식 확인에 앞서 주소 양끝의 공백을 제거합니다. */
    public InvitationCreateRequest {
        email = email == null ? null : email.strip();
    }

    /** 진단 문자열에 수신자의 개인정보를 노출하지 않습니다. */
    @Override
    public String toString() {
        return "InvitationCreateRequest";
    }
}
