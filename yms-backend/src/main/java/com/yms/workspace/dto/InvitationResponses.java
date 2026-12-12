package com.yms.workspace.dto;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/** 제작팀 초대를 발신자와 수신자의 조회 계약에 맞게 반환합니다. */
public final class InvitationResponses {
    private InvitationResponses() {
    }

    /** 관리자에게 반환하는 발송 초대 항목입니다. */
    public record Sent(long invitationId, long workspaceId, String email, String inviterName, String status,
                       Instant sentAt, Instant expiresAt, Instant respondedAt) {
    }

    /** 인증 사용자가 수신한 초대 항목입니다. */
    public record Incoming(long invitationId, long workspaceId, String workspaceName, String inviterName,
                            String status, Instant sentAt, Instant expiresAt) {
    }

    /** 발송 내역의 필터와 페이지 보정 결과입니다. */
    public record SentPage(List<Sent> items, long totalCount, long page, int size) {
    }

    /** 수락 시 SCR-03에 추가하거나 선택할 제작팀 항목입니다. */
    public record JoinedWorkspace(long workspaceId, String name, String myRole, long activeProjectCount) {
    }

    /** 초대 응답 상태와 수락한 경우의 제작팀을 반환합니다. */
    public record Answer(long invitationId, String status,
                         @JsonInclude(JsonInclude.Include.NON_NULL) JoinedWorkspace workspace) {
    }

    /** 생성 후 메일 시도 결과를 포함한 성공 응답에 사용합니다. */
    public record Created(Sent data, String message) {
    }
}
