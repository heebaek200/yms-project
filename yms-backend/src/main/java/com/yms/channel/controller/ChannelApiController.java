package com.yms.channel.controller;

import java.util.List;

import com.yms._core.response.ApiResponse;
import com.yms._core.security.YmsPrincipal;
import com.yms.channel.dto.ChannelDeletionResponse;
import com.yms.channel.dto.ChannelRequest;
import com.yms.channel.dto.ChannelResponse;
import com.yms.channel.service.ChannelService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 제작팀 채널을 조회하고 관리하는 API다. */
@RestController
@RequestMapping("/api/workspaces/{workspaceId}/channels")
public class ChannelApiController {
    private final ChannelService channels;

    /** 채널의 조회와 변경을 처리하는 서비스를 연결한다. */
    public ChannelApiController(ChannelService channels) {
        this.channels = channels;
    }

    /** 활성 여부와 채널명 조건으로 제작팀 채널을 조회한다. */
    @GetMapping
    public ApiResponse<List<ChannelResponse>> list(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable long workspaceId, @RequestParam(required = false) String activeOnly,
            @RequestParam(required = false) String keyword) {
        return ApiResponse.success(channels.list(principal.userId(), workspaceId, activeOnly, keyword));
    }

    /** 제작팀에 새 수동 채널을 등록한다. */
    @PostMapping
    public ResponseEntity<ApiResponse<ChannelResponse>> create(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable long workspaceId, @RequestBody ChannelRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(channels.create(principal.userId(), workspaceId, request)));
    }

    /** 제출한 채널 필드와 활성 상태를 수정한다. */
    @PatchMapping("/{channelId}")
    public ApiResponse<ChannelResponse> update(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable long workspaceId, @PathVariable long channelId, @RequestBody ChannelRequest request) {
        return ApiResponse.success(channels.update(principal.userId(), workspaceId, channelId, request));
    }

    /** 업무 이력이 없는 제작팀 채널을 삭제한다. */
    @DeleteMapping("/{channelId}")
    public ApiResponse<ChannelDeletionResponse> delete(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable long workspaceId, @PathVariable long channelId) {
        return ApiResponse.success(channels.delete(principal.userId(), workspaceId, channelId));
    }
}
