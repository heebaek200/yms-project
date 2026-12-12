package com.yms.video.service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.project.entity.VideoProject;
import com.yms.video.entity.VideoContent;
import com.yms.video.entity.VideoContentPrimaryProjectHistory;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 프로젝트를 논리 삭제할 때 콘텐츠의 새 대표 선정과 이력을 같은 트랜잭션으로 묶습니다. */
@Service
public class VideoContentProjectDeletion {
    private final EntityManager entities;

    /** 콘텐츠 변경에 사용할 영속성 컨텍스트를 받습니다. */
    public VideoContentProjectDeletion(EntityManager entities) {
        this.entities = entities;
    }

    /** 대표인 콘텐츠들의 연관 프로젝트를 찾아 프로젝트 행부터 정해진 순서로 잠글 수 있게 합니다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Long> connectedProjects(long projectId) {
        return entities.createQuery("""
                SELECT DISTINCT link.id.projectId FROM ProjectVideoContent link JOIN link.videoContent content
                WHERE content.primaryProjectId = :projectId AND content.deletedAt IS NULL
                """, Long.class).setParameter("projectId", projectId).getResultList();
    }

    /** 이미 프로젝트를 잠근 삭제 요청에서 유효한 재지정을 적용합니다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reassign(VideoProject deleting, Map<Long, VideoProject> lockedProjects, Map<Long, Long> reassignments,
            long actorMemberId, boolean workspaceManager, Instant now) {
        List<VideoContent> contents = entities.createQuery("""
                SELECT v FROM VideoContent v WHERE v.workspaceId = :workspaceId AND v.deletedAt IS NULL
                AND v.primaryProjectId = :projectId ORDER BY v.videoContentId
                """, VideoContent.class).setParameter("workspaceId", deleting.getWorkspaceId())
                .setParameter("projectId", deleting.getProjectId()).setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .getResultList();
        Set<Long> contentIds = contents.stream().map(VideoContent::getVideoContentId).collect(Collectors.toSet());
        if (!contentIds.containsAll(reassignments.keySet())) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        for (VideoContent content : contents) {
            List<Long> candidates = candidates(content.getVideoContentId(), deleting.getProjectId(), deleting.getWorkspaceId());
            Long targetId = reassignments.get(content.getVideoContentId());
            if (targetId == null && candidates.isEmpty()) {
                continue;
            }
            if (targetId == null || !candidates.contains(targetId) || !lockedProjects.containsKey(targetId)) {
                throw new ApiException(ApiErrorCode.PRIMARY_PROJECT_REASSIGNMENT_REQUIRED);
            }
            VideoProject target = lockedProjects.get(targetId);
            if (!workspaceManager && (!Objects.equals(deleting.getProjectGroupId(), target.getProjectGroupId())
                    || !canManage(target, actorMemberId))) {
                throw new ApiException(ApiErrorCode.INSUFFICIENT_PROJECT_PERMISSIONS);
            }
            content.changePrimaryProject(targetId);
            entities.persist(new VideoContentPrimaryProjectHistory(content.getVideoContentId(), deleting.getProjectId(),
                    targetId, deleting.getProjectGroupId(), target.getProjectGroupId(), null, null, actorMemberId, now));
        }
    }

    private List<Long> candidates(long contentId, long projectId, long workspaceId) {
        return entities.createQuery("""
                SELECT p.projectId FROM ProjectVideoContent link JOIN link.project p
                WHERE link.id.videoContentId = :contentId AND p.projectId <> :projectId
                  AND p.workspaceId = :workspaceId AND p.deletedAt IS NULL AND p.archivedAt IS NULL
                """, Long.class).setParameter("contentId", contentId).setParameter("projectId", projectId)
                .setParameter("workspaceId", workspaceId).getResultList();
    }

    private boolean canManage(VideoProject target, long actorMemberId) {
        return target.getOwnerMemberId() == actorMemberId || !entities.createQuery("""
                SELECT pm.projectMemberId FROM ProjectMember pm WHERE pm.projectId = :projectId
                AND pm.workspaceMemberId = :actorMemberId AND pm.isActive = true AND pm.permissionLevel = 'EDIT'
                """, Long.class).setParameter("projectId", target.getProjectId()).setParameter("actorMemberId", actorMemberId)
                .setMaxResults(1).getResultList().isEmpty();
    }
}
