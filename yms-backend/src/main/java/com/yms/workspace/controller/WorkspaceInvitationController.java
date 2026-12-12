package com.yms.workspace.controller;

import java.util.List;

import com.yms._core.response.ApiResponse;
import com.yms._core.security.YmsPrincipal;
import com.yms.workspace.dto.InvitationCreateRequest;
import com.yms.workspace.dto.InvitationResponses.Answer;
import com.yms.workspace.dto.InvitationResponses.Created;
import com.yms.workspace.dto.InvitationResponses.Incoming;
import com.yms.workspace.dto.InvitationResponses.Sent;
import com.yms.workspace.dto.InvitationResponses.SentPage;
import com.yms.workspace.service.WorkspaceInvitationService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 제작팀 초대의 생성, 발송 및 수신 조회, 수락·거절·취소 API를 제공합니다. */
@RestController
@RequestMapping("/api")
public class WorkspaceInvitationController {
    private final WorkspaceInvitationService invitations;

    /** 제작팀 초대 업무 서비스를 받습니다. */
    public WorkspaceInvitationController(WorkspaceInvitationService invitations) {
        this.invitations = invitations;
    }

    /** 본인이 받은 제작팀 초대를 조회합니다. */
    @GetMapping("/workspace-invitations")
    public ApiResponse<List<Incoming>> incoming(@AuthenticationPrincipal YmsPrincipal principal,
            @RequestParam(required = false) String status) {
        return ApiResponse.success(invitations.incoming(principal.userId(), status));
    }

    /** 현재 제작팀의 관리자에게 발송한 초대를 페이지로 반환합니다. */
    @GetMapping("/workspaces/{workspaceId}/invitations")
    public ApiResponse<SentPage> sent(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable @Positive long workspaceId, @RequestParam(required = false) String status,
            @RequestParam(required = false) String keyword, @RequestParam(required = false) String page,
            @RequestParam(required = false) String size) {
        return ApiResponse.success(invitations.sent(principal.userId(), workspaceId, status, keyword, page, size));
    }

    /** 발송을 예약해 초대를 만들고 등록 여부에 따라 알림 또는 메일을 전달합니다. */
    @PostMapping("/workspaces/{workspaceId}/invitations")
    public ResponseEntity<ApiResponse<Sent>> create(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable @Positive long workspaceId, @RequestBody @Valid InvitationCreateRequest request) {
        Created created = invitations.create(principal.userId(), workspaceId, request.email());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(created.message(), created.data()));
    }

    /** 본인이 받은 초대를 수락하고 제작팀에 MEMBER로 참여합니다. */
    @PostMapping("/workspace-invitations/{invitationId}/accept")
    public ApiResponse<Answer> accept(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable @Positive long invitationId) {
        return ApiResponse.success("Workspace 초대를 수락했습니다.",
                invitations.accept(principal.userId(), invitationId));
    }

    /** 본인이 받은 대기 초대를 거절합니다. */
    @PostMapping("/workspace-invitations/{invitationId}/reject")
    public ApiResponse<Answer> reject(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable @Positive long invitationId) {
        return ApiResponse.success("Workspace 초대를 거절했습니다.",
                invitations.reject(principal.userId(), invitationId));
    }

    /** 제작팀 관리자가 유효한 대기 초대를 취소합니다. */
    @DeleteMapping("/workspace-invitations/{invitationId}")
    public ApiResponse<Sent> cancel(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable @Positive long invitationId) {
        return ApiResponse.success(invitations.cancel(principal.userId(), invitationId));
    }

}
