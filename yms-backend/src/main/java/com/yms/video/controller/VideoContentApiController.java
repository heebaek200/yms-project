package com.yms.video.controller;

import com.yms._core.response.ApiResponse;
import com.yms._core.security.YmsPrincipal;
import com.yms.project.dto.ProjectViews.Detail;
import com.yms.video.dto.VideoContentResponse;
import com.yms.video.dto.VideoRequests.Create;
import com.yms.video.dto.VideoRequests.Edit;
import com.yms.video.dto.VideoRequests.Primary;
import com.yms.video.dto.VideoRequests.Version;
import com.yms.video.service.VideoContentService;
import com.yms.video.service.VideoContentService.Unlinked;
import com.yms.video.service.VideoProjectCandidates;
import com.yms.video.service.VideoProjectCandidates.Candidates;
import jakarta.validation.constraints.Positive;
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

/** 프로젝트의 결과물과 프로젝트 간 영상 연결을 관리하는 API입니다. */
@RestController
@RequestMapping("/api")
public class VideoContentApiController {
    private final VideoContentService contents;
    private final VideoProjectCandidates candidates;

    /** 결과물 변경과 연결 후보 조회를 각 업무 서비스에 연결합니다. */
    public VideoContentApiController(VideoContentService contents, VideoProjectCandidates candidates) {
        this.contents = contents;
        this.candidates = candidates;
    }

    /** 선택적인 첫 게시물과 프로젝트 대표 연결을 함께 생성합니다. */
    @PostMapping("/projects/{projectId}/video-contents")
    public ResponseEntity<ApiResponse<VideoContentResponse>> create(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable @Positive long projectId, @RequestBody Create request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(contents.create(principal.userId(), projectId, request.validated())));
    }

    /** 결과물의 제목 또는 영상 유형을 수정합니다. */
    @PatchMapping("/video-contents/{contentId}")
    public ApiResponse<VideoContentResponse> edit(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable @Positive long contentId, @RequestBody Edit request) {
        return ApiResponse.success(contents.edit(principal.userId(), contentId, request.validated()));
    }

    /** 게시 이전 한 프로젝트에만 연결되어 있던 결과물을 삭제합니다. */
    @DeleteMapping("/video-contents/{contentId}")
    public ApiResponse<Detail> delete(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable @Positive long contentId, @RequestBody Version request) {
        return ApiResponse.success(contents.delete(principal.userId(), contentId, request.validated()));
    }

    /** 조회 가능한 연결 및 현재 새로 연결할 수 있는 후보 페이지를 반환합니다. */
    @GetMapping("/video-contents/{contentId}/project-candidates")
    public ApiResponse<Candidates> candidates(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable @Positive long contentId, @RequestParam String sourceProjectId,
            @RequestParam(required = false) String keyword, @RequestParam(required = false) String page,
            @RequestParam(required = false) String size) {
        return ApiResponse.success(candidates.list(principal.userId(), contentId, sourceProjectId, keyword, page, size));
    }

    /** 현재 결과물에 동일한 제작팀의 다른 관리 가능한 프로젝트를 연결합니다. */
    @PostMapping("/video-contents/{contentId}/projects/{projectId}")
    public ApiResponse<VideoContentResponse> connect(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable @Positive long contentId, @PathVariable @Positive long projectId, @RequestBody Version request) {
        return ApiResponse.success(contents.connect(principal.userId(), contentId, projectId, request.validated()));
    }

    /** 대표와 마지막 연결을 보호하면서 한 연결을 해제합니다. */
    @DeleteMapping("/video-contents/{contentId}/projects/{projectId}")
    public ApiResponse<Unlinked> disconnect(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable @Positive long contentId, @PathVariable @Positive long projectId, @RequestBody Version request) {
        return ApiResponse.success(contents.disconnect(principal.userId(), contentId, projectId, request.validated()));
    }

    /** 기존 연결 유지와 함께 대표 프로젝트를 바꾸고 사유를 저장합니다. */
    @PatchMapping("/video-contents/{contentId}/primary-project")
    public ApiResponse<VideoContentResponse> primary(@AuthenticationPrincipal YmsPrincipal principal,
            @PathVariable @Positive long contentId, @RequestBody Primary request) {
        return ApiResponse.success(contents.changePrimary(principal.userId(), contentId, request.validated()));
    }
}
