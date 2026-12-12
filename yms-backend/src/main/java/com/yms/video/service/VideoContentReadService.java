package com.yms.video.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.yms.video.dto.VideoContentResponse;
import com.yms.video.dto.VideoContentResponse.Performance;
import com.yms.video.dto.VideoContentResponse.PrimaryChange;
import com.yms.video.dto.VideoContentResponse.Publication;
import com.yms.video.dto.VideoContentResponse.PublicationChange;
import com.yms.video.entity.VideoContent;
import com.yms.video.entity.VideoContentPrimaryProjectHistory;
import com.yms.youtube.entity.VideoPerformance;
import com.yms.youtube.entity.YoutubePublication;
import com.yms.youtube.entity.YoutubePublicationStatusHistory;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 프로젝트 상세와 결과물 변경 응답에 같은 §11.0 콘텐츠 보기를 제공합니다. */
@Service
public class VideoContentReadService {
    private static final Duration METRIC_LIFETIME = Duration.ofDays(30);
    private final EntityManager entities;
    private final Clock clock;

    /** 표시용 관계와 공개 지표 보관 기간에 사용할 저장소와 시계를 받습니다. */
    public VideoContentReadService(EntityManager entities, Clock clock) {
        this.entities = entities;
        this.clock = clock;
    }

    /** 접근을 확인한 프로젝트의 결과물을 같은 사용자 범위에서 반환합니다. */
    @Transactional(readOnly = true)
    public List<VideoContentResponse> forProject(long userId, long workspaceId, long projectId, boolean manager) {
        List<VideoContent> contents = entities.createQuery("""
                SELECT v FROM ProjectVideoContent link JOIN link.videoContent v
                WHERE link.id.projectId = :projectId AND v.workspaceId = :workspaceId AND v.deletedAt IS NULL
                ORDER BY v.videoContentId
                """, VideoContent.class).setParameter("projectId", projectId).setParameter("workspaceId", workspaceId)
                .getResultList();
        if (contents.isEmpty()) {
            return List.of();
        }
        Visibility visibility = visibility(userId, workspaceId, manager);
        Instant asOf = clock.instant();
        return contents.stream().map(content -> view(content, visibility, asOf)).toList();
    }

    /** 권한을 검사한 쓰기 흐름에서 방금 바뀐 결과물의 공개 응답을 만듭니다. */
    @Transactional(readOnly = true)
    public VideoContentResponse response(long userId, VideoContent content, boolean manager) {
        return view(content, visibility(userId, content.getWorkspaceId(), manager), clock.instant());
    }

    private VideoContentResponse view(VideoContent content, Visibility visibility, Instant asOf) {
        long contentId = content.getVideoContentId();
        List<Long> connected = entities.createQuery("""
                SELECT link.id.projectId FROM ProjectVideoContent link WHERE link.id.videoContentId = :id
                ORDER BY link.id.projectId
                """, Long.class).setParameter("id", contentId).getResultList();
        Long primaryId = visibility.projects().contains(content.getPrimaryProjectId()) ? content.getPrimaryProjectId() : null;
        return new VideoContentResponse(contentId, content.getTitle(), content.getVideoType(), content.getVersion(),
                primaryId, connected.stream().filter(visibility.projects()::contains).toList(), connected.size(),
                primaryHistory(contentId, visibility), publications(contentId, asOf));
    }

    private Visibility visibility(long userId, long workspaceId, boolean manager) {
        String restriction = manager ? "" : """
                AND EXISTS (SELECT pm.projectMemberId FROM ProjectMember pm JOIN pm.workspaceMember wm
                    WHERE pm.projectId = p.projectId AND pm.isActive = true AND wm.userId = :userId AND wm.status = 'ACTIVE')
                """;
        TypedQuery<Object[]> query = entities.createQuery("""
                SELECT p.projectId, p.projectGroupId FROM VideoProject p
                WHERE p.workspaceId = :workspaceId AND p.deletedAt IS NULL
                """ + restriction, Object[].class).setParameter("workspaceId", workspaceId);
        if (!manager) {
            query.setParameter("userId", userId);
        }
        List<Object[]> projects = query.getResultList();
        Set<Long> projectIds = projects.stream().map(row -> (Long) row[0]).collect(Collectors.toSet());
        Set<Long> groupIds = projects.stream().map(row -> (Long) row[1]).filter(id -> id != null).collect(Collectors.toSet());
        return new Visibility(manager, projectIds, groupIds);
    }

    private List<PrimaryChange> primaryHistory(long contentId, Visibility visibility) {
        List<VideoContentPrimaryProjectHistory> history = entities.createQuery("""
                SELECT h FROM VideoContentPrimaryProjectHistory h LEFT JOIN FETCH h.fromProject JOIN FETCH h.toProject
                JOIN FETCH h.changedByMember changer JOIN FETCH changer.user
                WHERE h.videoContentId = :id ORDER BY h.changedAt, h.primaryProjectHistoryId
                """, VideoContentPrimaryProjectHistory.class).setParameter("id", contentId).getResultList();
        List<VideoContentPrimaryProjectHistory> visible = history.stream().filter(h -> visibility.manager()
                || visibility.projects().contains(h.getToProjectId())
                   && (h.getFromProjectId() == null || visibility.projects().contains(h.getFromProjectId()))).toList();
        Set<Long> groupIds = visible.stream().flatMap(h -> java.util.stream.Stream.of(h.getFromProjectGroupId(),
                h.getToProjectGroupId())).filter(id -> id != null && (visibility.manager() || visibility.groups().contains(id)))
                .collect(Collectors.toSet());
        Map<Long, String> groupNames = new HashMap<>();
        if (!groupIds.isEmpty()) {
            entities.createQuery("SELECT g.projectGroupId, g.name FROM ProjectGroup g WHERE g.projectGroupId IN :ids",
                    Object[].class).setParameter("ids", groupIds).getResultList()
                    .forEach(row -> groupNames.put((Long) row[0], (String) row[1]));
        }
        return visible.stream().map(h -> new PrimaryChange(h.getFromProjectId(),
                h.getFromProject() == null ? null : h.getFromProject().getTitle(), h.getToProjectId(), h.getToProject().getTitle(),
                groupNames.containsKey(h.getFromProjectGroupId()) ? h.getFromProjectGroupId() : null,
                groupNames.get(h.getFromProjectGroupId()),
                groupNames.containsKey(h.getToProjectGroupId()) ? h.getToProjectGroupId() : null,
                groupNames.get(h.getToProjectGroupId()), h.getChangedByMember().getUser().getName(),
                h.getChangedAt(), h.getChangeReasonType(), h.getChangeReason())).toList();
    }

    private List<Publication> publications(long contentId, Instant asOf) {
        List<YoutubePublication> posts = entities.createQuery("""
                SELECT p FROM YoutubePublication p JOIN FETCH p.channel WHERE p.videoContentId = :id
                ORDER BY p.createdAt, p.publicationId
                """, YoutubePublication.class).setParameter("id", contentId).getResultList();
        if (posts.isEmpty()) {
            return List.of();
        }
        List<Long> ids = posts.stream().map(YoutubePublication::getPublicationId).toList();
        Map<Long, VideoPerformance> measures = entities.createQuery("""
                SELECT performance FROM VideoPerformance performance WHERE performance.publicationId IN :ids
                """, VideoPerformance.class).setParameter("ids", ids).getResultList().stream()
                .collect(Collectors.toMap(VideoPerformance::getPublicationId, Function.identity()));
        Map<Long, List<PublicationChange>> changes = entities.createQuery("""
                SELECT h FROM YoutubePublicationStatusHistory h JOIN FETCH h.changedByMember changer JOIN FETCH changer.user
                WHERE h.publicationId IN :ids ORDER BY h.changedAt, h.publicationStatusHistoryId
                """, YoutubePublicationStatusHistory.class).setParameter("ids", ids).getResultList().stream()
                .collect(Collectors.groupingBy(YoutubePublicationStatusHistory::getPublicationId,
                        Collectors.mapping(VideoContentReadService::publicationChange, Collectors.toList())));
        return posts.stream().map(p -> new Publication(p.getPublicationId(), p.getChannelId(), p.getChannel().getName(),
                p.getVersion(), p.getYoutubeVideoId(), "https://www.youtube.com/watch?v=" + p.getYoutubeVideoId(),
                p.getLifecycleStatus(), p.getRemovalReason(), p.getSupersededByPublicationId(), p.getPublishedAt(),
                p.getCreatedAt(), performance(measures.get(p.getPublicationId()), asOf),
                changes.getOrDefault(p.getPublicationId(), List.of()))).toList();
    }

    private static PublicationChange publicationChange(YoutubePublicationStatusHistory history) {
        return new PublicationChange(history.getFromStatus(), history.getToStatus(), history.getFromRemovalReason(),
                history.getToRemovalReason(), history.getRelatedPublicationId(), history.getChangedByMember().getUser().getName(),
                history.getChangedAt(), history.getChangeReason());
    }

    private static Performance performance(VideoPerformance row, Instant asOf) {
        if (row == null) {
            return null;
        }
        Instant success = row.getLastSuccessAt();
        boolean fresh = success != null && asOf.isBefore(success.plus(METRIC_LIFETIME));
        return new Performance(fresh ? row.getViewCount() : null, fresh ? row.getLikeCount() : null,
                fresh ? row.getCommentCount() : null, row.getSyncStatus(), row.getLastAttemptedAt(),
                fresh ? success : null, row.getLastErrorMessage());
    }

    private record Visibility(boolean manager, Set<Long> projects, Set<Long> groups) {
    }
}
