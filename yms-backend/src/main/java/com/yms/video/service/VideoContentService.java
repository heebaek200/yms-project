package com.yms.video.service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.integration.youtube.YouTubeClient;
import com.yms.project.dto.ProjectViews.Detail;
import com.yms.project.entity.VideoProject;
import com.yms.project.service.ProjectReadService;
import com.yms.video.dto.VideoContentResponse;
import com.yms.video.dto.VideoRequests.CreateValues;
import com.yms.video.dto.VideoRequests.EditValues;
import com.yms.video.dto.VideoRequests.PrimaryValues;
import com.yms.video.entity.ProjectVideoContent;
import com.yms.video.entity.ProjectVideoContentId;
import com.yms.video.entity.VideoContent;
import com.yms.video.entity.VideoContentPrimaryProjectHistory;
import com.yms.video.service.VideoAccess.Actor;
import com.yms.video.service.VideoAccess.Scope;
import com.yms.youtube.dto.PublicationRequests.RegistrationValues;
import com.yms.youtube.service.YoutubePublicationService;
import com.yms.youtube.service.YoutubePublications;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** 영상 결과물과 대표·추가 프로젝트의 연결을 권한과 최신 버전에 맞추어 변경합니다. */
@Service
public class VideoContentService {
    private static final ApiErrorCode MISSING = ApiErrorCode.VIDEO_CONTENT_NOT_FOUND;
    private static final ApiErrorCode FORBIDDEN = ApiErrorCode.VIDEO_CONTENT_FORBIDDEN;
    private final EntityManager entities;
    private final VideoAccess access;
    private final VideoContentReadService views;
    private final ProjectReadService projects;
    private final YoutubePublications posts;
    private final YoutubePublicationService publicationService;
    private final YouTubeClient provider;
    private final Clock clock;
    private final TransactionTemplate read;
    private final TransactionTemplate write;

    /** 공개 API 호출을 DB의 등록 트랜잭션과 분리하고 현재 권한을 잠금 안에서 다시 검증합니다. */
    public VideoContentService(EntityManager entities, VideoAccess access, VideoContentReadService views,
            ProjectReadService projects, YoutubePublications posts, YoutubePublicationService publicationService,
            YouTubeClient provider, Clock clock, PlatformTransactionManager transactions) {
        this.entities = entities;
        this.access = access;
        this.views = views;
        this.projects = projects;
        this.posts = posts;
        this.publicationService = publicationService;
        this.provider = provider;
        this.clock = clock;
        this.read = new TransactionTemplate(transactions);
        this.read.setReadOnly(true);
        this.write = new TransactionTemplate(transactions);
        this.write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** 대표 연결과 선택적인 YouTube 게시물을 첫 결과물과 함께 생성합니다. */
    public VideoContentResponse create(long userId, long projectId, CreateValues input) {
        RegistrationValues publication = input.publication();
        CreationPreview preview = read.execute(status -> {
            VideoProject project = access.project(userId, projectId);
            long workspaceId = project.getWorkspaceId();
            Actor actor = access.requireActor(userId, workspaceId, ApiErrorCode.PROJECT_NOT_FOUND);
            checkProject(actor, project);
            Long channelId = null;
            if (publication != null) {
                channelId = publication.channelId() == null ? project.getChannelId() : publication.channelId();
                posts.activeChannel(workspaceId, channelId, false);
                posts.rejectDuplicate(userId, workspaceId, publication.videoId());
            }
            return new CreationPreview(workspaceId, channelId);
        });
        if (publication != null) {
            provider.requirePublicVideo(publication.videoId());
        }
        try {
            return write.execute(status -> save(userId, projectId, input, preview));
        } catch (RuntimeException failure) {
            throw publication == null ? failure
                    : posts.translateDuplicate(userId, preview.workspaceId(), publication.videoId(), failure);
        }
    }

    /** 일부 일반 정보를 수정하며 버전이 같고 변화가 없으면 기존 버전을 반환합니다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public VideoContentResponse edit(long userId, long contentId, EditValues values) {
        Scope scope = lock(userId, contentId, null);
        checkVersion(scope, values.version());
        scope.content().changeDetails(values.title(), values.type());
        return response(userId, scope);
    }

    /** 한 프로젝트만 연결된 게시 전 결과물을 물리적으로 삭제하고 프로젝트 상세를 반환합니다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Detail delete(long userId, long contentId, long expectedVersion) {
        Scope scope = lock(userId, contentId, null);
        checkVersion(scope, expectedVersion);
        if (!entities.createQuery("""
                SELECT p.publicationId FROM YoutubePublication p WHERE p.videoContentId = :id
                """, Long.class).setParameter("id", contentId).setMaxResults(1).getResultList().isEmpty()) {
            throw new ApiException(ApiErrorCode.VIDEO_CONTENT_HAS_PUBLICATIONS);
        }
        if (scope.connected().size() != 1) {
            throw new ApiException(ApiErrorCode.VIDEO_CONTENT_MULTIPLE_PROJECTS);
        }
        long projectId = scope.connected().iterator().next();
        entities.createQuery("DELETE FROM VideoContentPrimaryProjectHistory h WHERE h.videoContentId = :id")
                .setParameter("id", contentId).executeUpdate();
        entities.createQuery("DELETE FROM ProjectVideoContent link WHERE link.id.videoContentId = :id")
                .setParameter("id", contentId).executeUpdate();
        entities.remove(scope.content());
        entities.flush();
        return projects.detail(userId, projectId);
    }

    /** 편집 가능하고 활성인 프로젝트를 연결하며 실제 관계 변경에만 버전을 증가시킵니다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public VideoContentResponse connect(long userId, long contentId, long projectId, long expectedVersion) {
        Scope scope = lockForTarget(userId, contentId, projectId);
        checkVersion(scope, expectedVersion);
        if (!scope.connected().contains(projectId)) {
            entities.persist(new ProjectVideoContent(projectId, contentId, now()));
            advanceVersion(scope.content());
        }
        return response(userId, scope);
    }

    /** 대표와 마지막 연결을 유지하면서 추가 연결만 해제합니다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Unlinked disconnect(long userId, long contentId, long projectId, long expectedVersion) {
        Scope scope = lockForTarget(userId, contentId, projectId);
        checkVersion(scope, expectedVersion);
        if (!scope.connected().contains(projectId)) {
            throw new ApiException(ApiErrorCode.PROJECT_NOT_LINKED_TO_VIDEO_CONTENT);
        }
        if (scope.connected().size() == 1) {
            throw new ApiException(ApiErrorCode.LAST_VIDEO_CONTENT_PROJECT);
        }
        if (scope.content().getPrimaryProjectId() == projectId) {
            throw new ApiException(ApiErrorCode.PRIMARY_PROJECT_UNLINK_FORBIDDEN);
        }
        ProjectVideoContent link = entities.find(ProjectVideoContent.class, new ProjectVideoContentId(projectId, contentId));
        entities.remove(link);
        advanceVersion(scope.content());
        return new Unlinked(contentId, scope.content().getVersion());
    }

    /** 연결을 유지하면서 새 대표를 지정하고 변경 당시 프로젝트 그룹을 이력에 남깁니다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public VideoContentResponse changePrimary(long userId, long contentId, PrimaryValues input) {
        Scope scope = lockForTarget(userId, contentId, input.projectId());
        VideoProject target = scope.projects().get(input.projectId());
        checkVersion(scope, input.version());
        if (!scope.connected().contains(input.projectId())) {
            throw new ApiException(ApiErrorCode.PROJECT_NOT_LINKED_TO_VIDEO_CONTENT);
        }
        long oldId = scope.content().getPrimaryProjectId();
        if (oldId != input.projectId()) {
            VideoProject old = scope.projects().get(oldId);
            if (old.getDeletedAt() == null && old.getArchivedAt() != null) {
                throw new ApiException(ApiErrorCode.ARCHIVED_PROJECT_VIDEO_CONTENT_CHANGE_FORBIDDEN);
            }
            if (!scope.actor().manager() && (!Objects.equals(old.getProjectGroupId(), target.getProjectGroupId())
                    || !access.manages(scope.actor(), old))) {
                throw new ApiException(FORBIDDEN);
            }
            scope.content().changePrimaryProject(input.projectId());
            entities.persist(new VideoContentPrimaryProjectHistory(contentId, oldId, input.projectId(),
                    old.getProjectGroupId(), target.getProjectGroupId(), input.reasonType(), input.reason(),
                    scope.actor().memberId(), now()));
        }
        return response(userId, scope);
    }

    private VideoContentResponse save(long userId, long projectId, CreateValues input, CreationPreview preview) {
        Actor actor = access.lockActors(List.of(userId), preview.workspaceId()).get(userId);
        if (actor == null) {
            throw new ApiException(ApiErrorCode.PROJECT_NOT_FOUND);
        }
        RegistrationValues publication = input.publication();
        if (publication != null) {
            posts.activeChannel(preview.workspaceId(), preview.channelId(), true);
        }
        VideoProject project = access.lockProject(projectId, preview.workspaceId());
        if (!access.readable(actor, project)) {
            throw new ApiException(ApiErrorCode.PROJECT_NOT_FOUND);
        }
        checkProject(actor, project);
        if (publication != null) {
            if (publication.channelId() == null && !preview.channelId().equals(project.getChannelId())) {
                throw new ApiException(ApiErrorCode.PROJECT_VERSION_CONFLICT);
            }
            posts.rejectDuplicate(userId, preview.workspaceId(), publication.videoId());
        }
        Instant now = now();
        VideoContent content = new VideoContent(preview.workspaceId(), projectId, input.title(), input.type(), now);
        entities.persist(content);
        entities.persist(new ProjectVideoContent(projectId, content.getVideoContentId(), now));
        entities.persist(new VideoContentPrimaryProjectHistory(content.getVideoContentId(), null, projectId,
                null, project.getProjectGroupId(), null, null, actor.memberId(), now));
        if (publication != null) {
            publicationService.registerInitial(content, preview.channelId(), publication, actor.memberId(), now);
        }
        entities.flush();
        return views.response(userId, content, actor.manager());
    }

    private Scope lock(long userId, long contentId, Long target) {
        return access.lock(userId, contentId, target, () -> {}, MISSING, FORBIDDEN);
    }

    private Scope lockForTarget(long userId, long contentId, long target) {
        Scope scope = access.lock(userId, contentId, target, () -> {}, MISSING, null);
        checkProject(scope.actor(), access.requireTarget(scope, target));
        if (!access.canManage(scope)) {
            throw new ApiException(FORBIDDEN);
        }
        return scope;
    }

    private void checkProject(Actor actor, VideoProject project) {
        if (!access.manages(actor, project)) {
            throw new ApiException(FORBIDDEN);
        }
        if (project.getArchivedAt() != null) {
            throw new ApiException(ApiErrorCode.ARCHIVED_PROJECT_VIDEO_CONTENT_CHANGE_FORBIDDEN);
        }
    }

    private static void checkVersion(Scope scope, long expected) {
        if (scope.content().getVersion() != expected) {
            throw new ApiException(ApiErrorCode.VIDEO_CONTENT_VERSION_CONFLICT);
        }
    }

    private void advanceVersion(VideoContent content) {
        entities.lock(content, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
    }

    private VideoContentResponse response(long userId, Scope scope) {
        entities.flush();
        return views.response(userId, scope.content(), scope.actor().manager());
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }

    private record CreationPreview(long workspaceId, Long channelId) {
    }

    /** 연결 해제 후 화면이 후속 상세를 조회하기 위한 최신 콘텐츠 버전입니다. */
    public record Unlinked(long videoContentId, long version) {
    }
}
