package com.yms.video.service;

import java.util.List;
import java.util.Locale;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.response.PageResponse;
import com.yms.project.entity.VideoProject;
import com.yms.video.dto.VideoRequests;
import com.yms.video.service.VideoAccess.Scope;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 현재 연결과 편집 가능한 미연결 프로젝트를 서로 다른 조회 범위로 반환합니다. */
@Service
public class VideoProjectCandidates {
    private final EntityManager entities;
    private final VideoAccess access;

    /** 조회 권한과 검색 페이지에 사용할 영속성 컨텍스트를 받습니다. */
    public VideoProjectCandidates(EntityManager entities, VideoAccess access) {
        this.entities = entities;
        this.access = access;
    }

    /** 기준 프로젝트를 확인하고 미연결 목록에만 제목 검색과 페이지를 적용합니다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Candidates list(long userId, long contentId, String source, String word, String page, String size) {
        long sourceId = VideoRequests.positive(source);
        long requestedPage = page == null ? 1 : VideoRequests.positive(page);
        long requestedSize = size == null ? 20 : VideoRequests.positive(size);
        if (requestedSize > 100) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        Scope scope = access.read(userId, contentId, ApiErrorCode.VIDEO_CONTENT_NOT_FOUND);
        VideoProject sourceProject = scope.projects().get(sourceId);
        if (!scope.connected().contains(sourceId) || sourceProject == null || !access.readable(scope.actor(), sourceProject)) {
            throw new ApiException(ApiErrorCode.VIDEO_CONTENT_NOT_FOUND);
        }
        boolean archived = sourceProject.getArchivedAt() != null;
        if (!archived && !access.manages(scope.actor(), sourceProject)) {
            throw new ApiException(ApiErrorCode.VIDEO_CONTENT_FORBIDDEN);
        }
        List<ProjectOption> connected = scope.connected().stream().map(scope.projects()::get)
                .filter(project -> project != null && access.readable(scope.actor(), project))
                .map(project -> option(project, true, scope.content().getPrimaryProjectId().equals(project.getProjectId()),
                        !archived && project.getArchivedAt() == null && access.manages(scope.actor(), project)))
                .toList();
        if (archived) {
            return new Candidates(List.of(), 1, (int) requestedSize, 0, 1, connected);
        }
        String keyword = word == null ? "" : word.trim().toLowerCase(Locale.ROOT);
        long total = filter(Long.class, "SELECT COUNT(p.projectId)", scope, keyword).getSingleResult();
        PageResponse.Window window = PageResponse.window(requestedPage, (int) requestedSize, total, PageResponse.Numbering.ONE_BASED);
        List<ProjectOption> items = total == 0 ? List.of() : filter(VideoProject.class, "SELECT p", scope, keyword)
                .setFirstResult(Math.toIntExact(window.offset())).setMaxResults(window.pageSize()).getResultList().stream()
                .map(project -> option(project, false, false, true)).toList();
        return new Candidates(items, window.page(), window.pageSize(), window.totalCount(), window.totalPages(), connected);
    }

    private <T> TypedQuery<T> filter(Class<T> type, String select, Scope scope, String keyword) {
        boolean manager = scope.actor().manager();
        String permission = manager ? "" : """
                AND (p.ownerMemberId = :member OR EXISTS (SELECT pm.projectMemberId FROM ProjectMember pm
                    WHERE pm.projectId = p.projectId AND pm.workspaceMemberId = :member
                    AND pm.isActive = true AND pm.permissionLevel = 'EDIT'))
                """;
        String keywordFilter = keyword.isEmpty() ? "" : " AND LOWER(p.title) LIKE :keyword ESCAPE '!'";
        String order = type == VideoProject.class ? " ORDER BY p.projectId" : "";
        TypedQuery<T> query = entities.createQuery(select + """
                 FROM VideoProject p WHERE p.workspaceId = :workspace AND p.deletedAt IS NULL AND p.archivedAt IS NULL
                 AND NOT EXISTS (SELECT link.id.projectId FROM ProjectVideoContent link
                     WHERE link.id.videoContentId = :content AND link.id.projectId = p.projectId)
                """ + permission + keywordFilter + order, type)
                .setParameter("workspace", scope.content().getWorkspaceId()).setParameter("content", scope.content().getVideoContentId());
        if (!manager) {
            query.setParameter("member", scope.actor().memberId());
        }
        if (!keyword.isEmpty()) {
            query.setParameter("keyword", "%" + keyword.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%");
        }
        return query;
    }

    private static ProjectOption option(VideoProject project, boolean connected, boolean primary, boolean canManage) {
        String groupName = project.getProjectGroup() == null ? null : project.getProjectGroup().getName();
        return new ProjectOption(project.getProjectId(), project.getTitle(), project.getProjectGroupId(), groupName,
                project.getArchivedAt() != null, connected, primary, canManage);
    }

    /** 화면에 표시할 프로젝트와 현재 연결·편집 상태입니다. */
    public record ProjectOption(long projectId, String title, Long projectGroupId, String projectGroupName, boolean archived,
            boolean connected, boolean primary, boolean canManage) {
    }

    /** 서로 독립적인 연결 목록과 미연결 후보 페이지입니다. */
    public record Candidates(List<ProjectOption> items, long page, int pageSize, long totalCount, long totalPages,
            List<ProjectOption> connectedProjects) {
    }
}
