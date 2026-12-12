package com.yms.project.service;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.realtime.ChatAccessLost;
import com.yms._core.realtime.StompReplies;
import com.yms.project.entity.ProjectMember;
import com.yms.project.entity.ProjectMemberHistory;
import com.yms.project.entity.VideoProject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

/** 제작팀을 나가는 멤버의 프로젝트 영향과 참여 종료를 처리합니다. */
@Service
public class ProjectWorkspaceDepartureService {
    private final EntityManager entities;
    private final ApplicationEventPublisher events;
    private final StompReplies stomp;

    /** 프로젝트 저장소와 커밋 이후 실시간 전파를 연결합니다. */
    public ProjectWorkspaceDepartureService(EntityManager entities, ApplicationEventPublisher events,
            StompReplies stomp) {
        this.entities = entities;
        this.events = events;
        this.stomp = stomp;
    }

    /** 소유권 이전 대상과 종료될 프로젝트 참여 및 미완료 담당 작업을 조회합니다. */
    @Transactional(readOnly = true)
    public DepartureProjects impact(long workspaceId, long memberId) {
        List<VideoProject> owned = entities.createQuery("""
                SELECT p FROM VideoProject p
                WHERE p.workspaceId = :workspaceId AND p.ownerMemberId = :memberId AND p.deletedAt IS NULL
                ORDER BY p.projectId
                """, VideoProject.class).setParameter("workspaceId", workspaceId).setParameter("memberId", memberId)
                .getResultList();
        Map<Long, Long> candidates = transferCandidates(owned, memberId);
        List<OwnedProject> projectResults = owned.stream().map(project -> new OwnedProject(project.getProjectId(),
                project.getTitle(), project.getStatus(), project.getArchivedAt() != null,
                candidates.getOrDefault(project.getProjectId(), 0L))).toList();
        long activeProjects = entities.createQuery("""
                SELECT COUNT(pm.projectMemberId) FROM ProjectMember pm JOIN pm.project p
                WHERE p.workspaceId = :workspaceId AND pm.workspaceMemberId = :memberId AND pm.isActive = true
                """, Long.class).setParameter("workspaceId", workspaceId).setParameter("memberId", memberId)
                .getSingleResult();
        long incompleteTasks = entities.createQuery("""
                SELECT COUNT(t.projectTaskId) FROM ProjectTask t JOIN t.assigneeProjectMember pm JOIN pm.project p
                WHERE p.workspaceId = :workspaceId AND pm.workspaceMemberId = :memberId AND pm.isActive = true
                  AND t.status <> 'COMPLETED'
                """, Long.class).setParameter("workspaceId", workspaceId).setParameter("memberId", memberId)
                .getSingleResult();
        return new DepartureProjects(projectResults, activeProjects, incompleteTasks);
    }

    /**
     * 잠근 제작팀 멤버의 소유권 조건을 재검증하고 활성 프로젝트 참여 및 채팅 접근을 종료합니다.
     *
     * @throws ApiException 논리 삭제되지 않은 소유 프로젝트가 남아 있을 때
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void depart(long workspaceId, long userId, long memberId, long actorMemberId, Instant now) {
        List<VideoProject> relevant = entities.createQuery("""
                SELECT p FROM VideoProject p WHERE p.workspaceId = :workspaceId
                  AND ((p.ownerMemberId = :memberId AND p.deletedAt IS NULL) OR EXISTS (
                    SELECT pm.projectMemberId FROM ProjectMember pm
                    WHERE pm.projectId = p.projectId AND pm.workspaceMemberId = :memberId AND pm.isActive = true
                  )) ORDER BY p.projectId
                """, VideoProject.class).setParameter("workspaceId", workspaceId).setParameter("memberId", memberId)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE).getResultList();
        if (relevant.stream().anyMatch(project -> project.getDeletedAt() == null
                && project.getOwnerMemberId() == memberId)) {
            throw new ApiException(ApiErrorCode.PROJECT_OWNERSHIP_TRANSFER_REQUIRED);
        }
        if (!relevant.isEmpty()) {
            List<Long> projectIds = relevant.stream().map(VideoProject::getProjectId).toList();
            List<ProjectMember> projectMembers = entities.createQuery("""
                    SELECT pm FROM ProjectMember pm WHERE pm.workspaceMemberId = :memberId AND pm.isActive = true
                      AND pm.projectId IN :projectIds ORDER BY pm.projectMemberId
                    """, ProjectMember.class).setParameter("memberId", memberId).setParameter("projectIds", projectIds)
                    .setLockMode(LockModeType.PESSIMISTIC_WRITE).getResultList();
            for (ProjectMember participation : projectMembers) {
                entities.persist(ProjectMemberHistory.workspaceDeparture(participation, actorMemberId, now));
                participation.endParticipation(now);
            }
            events.publishEvent(new RoomsRemoved(userId, workspaceId,
                    projectMembers.stream().map(ProjectMember::getProjectId).toList()));
        }
        events.publishEvent(ChatAccessLost.workspaceAccess(userId, workspaceId));
    }

    /** 커밋된 프로젝트 참여 종료를 기존 제작팀 채팅 구독에 전달합니다. */
    @TransactionalEventListener
    void deliverRoomRemoval(RoomsRemoved removal) {
        for (Long projectId : removal.projectIds()) {
            stomp.sendToUser(removal.userId(), "/user/queue/chat-room-updates",
                    Map.of("type", "ROOM_REMOVED", "workspaceId", removal.workspaceId(), "projectId", projectId));
        }
    }

    private Map<Long, Long> transferCandidates(List<VideoProject> owned, long memberId) {
        if (owned.isEmpty()) {
            return Map.of();
        }
        Map<Long, Long> counts = new HashMap<>();
        List<Long> projectIds = owned.stream().map(VideoProject::getProjectId).toList();
        for (Object[] row : entities.createQuery("""
                SELECT pm.projectId, COUNT(pm.projectMemberId) FROM ProjectMember pm JOIN pm.workspaceMember m
                WHERE pm.projectId IN :projectIds AND pm.workspaceMemberId <> :memberId
                  AND pm.isActive = true AND pm.permissionLevel = 'EDIT' AND m.status = 'ACTIVE'
                GROUP BY pm.projectId
                """, Object[].class).setParameter("projectIds", projectIds).setParameter("memberId", memberId)
                .getResultList()) {
            counts.put((Long) row[0], (Long) row[1]);
        }
        return counts;
    }

    /** 소유 중인 비삭제 프로젝트와 현재 참여, 담당 작업 영향입니다. */
    public record DepartureProjects(List<OwnedProject> owned, long activeParticipations, long incompleteAssignments) {
    }

    /** 소유권 이전이 필요하며 보관 여부와 이전 후보 수를 보여 주는 프로젝트입니다. */
    public record OwnedProject(long projectId, String title, String status, boolean archived, long candidates) {
    }

    private record RoomsRemoved(long userId, long workspaceId, List<Long> projectIds) {
    }
}
