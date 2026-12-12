package com.yms.youtube.controller;

import java.util.List;

import com.yms._core.response.ApiResponse;
import com.yms._core.security.YmsPrincipal;
import com.yms.video.dto.VideoContentResponse;
import com.yms.video.dto.VideoContentResponse.PublicationChange;
import com.yms.youtube.dto.PublicationRequests.Edit;
import com.yms.youtube.dto.PublicationRequests.Lifecycle;
import com.yms.youtube.dto.PublicationRequests.Registration;
import com.yms.youtube.service.YoutubePublicationService;
import com.yms.youtube.service.YoutubeSyncService;
import com.yms.youtube.service.YoutubeSyncService.Synced;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 공개 YouTube 게시물의 생명주기와 직접 성과 동기화를 제공합니다. */
@RestController
@RequestMapping("/api")
public class YoutubePublicationApiController {
    private final YoutubePublicationService publications;
    private final YoutubeSyncService synchronization;

    /** 영속 상태 변경과 외부 성과 동기화를 독립된 서비스에 연결합니다. */
    public YoutubePublicationApiController(YoutubePublicationService publications, YoutubeSyncService synchronization) {
        this.publications = publications;
        this.synchronization = synchronization;
    }

    /** 공개 YouTube 영상 ID를 결과물의 실제 게시 이력으로 추가합니다. */
    @PostMapping("/video-contents/{contentId}/youtube-publications")
    public ResponseEntity<ApiResponse<VideoContentResponse>> register(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable @Positive long contentId, @RequestBody Registration request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(publications.register(principal.userId(), contentId, request.validated())));
    }

    /** 최신 게시물의 게시 일시와 허용되는 채널 변경을 적용합니다. */
    @PatchMapping("/youtube-publications/{publicationId}")
    public ApiResponse<VideoContentResponse> edit(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable @Positive long publicationId, @RequestBody Edit request) {
        return ApiResponse.success(publications.edit(principal.userId(), publicationId, request.validated()));
    }

    /** 명시적인 종료 또는 복원 요청과 상태 이력을 함께 처리합니다. */
    @PatchMapping("/youtube-publications/{publicationId}/lifecycle")
    public ApiResponse<VideoContentResponse> lifecycle(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable @Positive long publicationId, @RequestBody Lifecycle request) {
        return ApiResponse.success(publications.lifecycle(principal.userId(), publicationId, request.validated()));
    }

    /** 조회 권한이 있는 게시물의 생명주기 이력을 시간순으로 가져옵니다. */
    @GetMapping("/youtube-publications/{publicationId}/status-histories")
    public ApiResponse<List<PublicationChange>> history(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable @Positive long publicationId) {
        return ApiResponse.success(publications.history(principal.userId(), publicationId));
    }

    /** 현재 공개 성과를 요청하며 동시에 실행되는 동일 게시물의 요청을 공유합니다. */
    @PostMapping("/youtube-publications/{publicationId}/sync")
    public ApiResponse<Synced> sync(@AuthenticationPrincipal YmsPrincipal principal, @PathVariable @Positive long publicationId) {
        return ApiResponse.success(synchronization.sync(principal.userId(), publicationId));
    }
}
