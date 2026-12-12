package com.yms.task.service;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.project.entity.ProjectMember;
import com.yms.project.entity.VideoProject;
import com.yms.workspace.entity.WorkspaceMember;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Component;

/** 작업의 프로젝트 권한을 확인하고 작업자·프로젝트의 공통 잠금 순서를 지킨다. */
@Component
class TaskProjectAccess {
    private final EntityManager entities;

    TaskProjectAccess(EntityManager entities) {
        this.entities = entities;
    }

    Scope read(long projectId, long userId) {
        VideoProject project = entities.find(VideoProject.class, projectId);
        requireProject(project);
        WorkspaceMember actor = entities.find(WorkspaceMember.class, memberId(project.getWorkspaceId(), userId));
        return requireRead(project, actor, Map.of());
    }

    Scope lockForWrite(long projectId, long userId, Collection<Long> assigneeIds) {
        // 스냅샷 엔티티를 영속성 컨텍스트에 담기 전에 관계 ID만 확인한다.
        long workspaceId = entities.createQuery("""
                SELECT project.workspaceId FROM VideoProject project
                WHERE project.projectId = :projectId AND project.deletedAt IS NULL
                """, Long.class).setParameter("projectId", projectId).getResultList().stream().findFirst()
                .orElseThrow(() -> new ApiException(ApiErrorCode.PROJECT_NOT_FOUND));
        long actorId = memberId(workspaceId, userId);
        TreeSet<Long> workMembers = new TreeSet<>();
        workMembers.add(actorId);
        TreeSet<Long> orderedAssignees = new TreeSet<>(assigneeIds);
        if (!orderedAssignees.isEmpty()) {
            workMembers.addAll(entities.createQuery("""
                    SELECT participant.workspaceMemberId FROM ProjectMember participant
                    WHERE participant.projectId = :projectId AND participant.projectMemberId IN :assigneeIds
                    """, Long.class).setParameter("projectId", projectId).setParameter("assigneeIds", orderedAssignees)
                    .getResultList());
        }
        for (Long memberId : workMembers) {
            entities.find(WorkspaceMember.class, memberId, LockModeType.PESSIMISTIC_WRITE);
        }
        WorkspaceMember actor = entities.find(WorkspaceMember.class, actorId);
        VideoProject project = entities.find(VideoProject.class, projectId, LockModeType.PESSIMISTIC_WRITE);
        requireProject(project);
        Scope allowed = requireRead(project, actor, Map.of());
        if (!allowed.editor()) {
            throw new ApiException(ApiErrorCode.INSUFFICIENT_PROJECT_PERMISSIONS);
        }
        if (project.getArchivedAt() != null) {
            throw new ApiException(ApiErrorCode.INVALID_RESOURCE_STATE);
        }

        Map<Long, ProjectMember> assignees = new LinkedHashMap<>();
        for (Long assigneeId : orderedAssignees) {
            ProjectMember participant = entities.createQuery("""
                    SELECT participant FROM ProjectMember participant
                    WHERE participant.projectId = :projectId AND participant.projectMemberId = :participantId
                    """, ProjectMember.class).setParameter("projectId", projectId)
                    .setParameter("participantId", assigneeId).setLockMode(LockModeType.PESSIMISTIC_WRITE)
                    .getResultList().stream().findFirst()
                    .orElseThrow(() -> new ApiException(ApiErrorCode.PROJECT_MEMBER_NOT_FOUND));
            if (!workMembers.contains(participant.getWorkspaceMemberId())) {
                throw new ApiException(ApiErrorCode.PROJECT_MEMBER_STATE_CHANGED);
            }
            assignees.put(assigneeId, participant);
        }
        return new Scope(project, actor, true, assignees);
    }

    private long memberId(long workspaceId, long userId) {
        return entities.createQuery("""
                SELECT workspaceMember.workspaceMemberId FROM WorkspaceMember workspaceMember
                WHERE workspaceMember.workspaceId = :workspaceId AND workspaceMember.userId = :userId
                  AND workspaceMember.status = 'ACTIVE'
                """, Long.class).setParameter("workspaceId", workspaceId).setParameter("userId", userId)
                .getResultList().stream().findFirst()
                .orElseThrow(() -> new ApiException(ApiErrorCode.FORBIDDEN_PROJECT_ACCESS));
    }

    private Scope requireRead(VideoProject project, WorkspaceMember actor, Map<Long, ProjectMember> assignees) {
        if (actor == null || !"ACTIVE".equals(actor.getStatus())) {
            throw new ApiException(ApiErrorCode.FORBIDDEN_PROJECT_ACCESS);
        }
        boolean manager = Objects.equals(project.getOwnerMemberId(), actor.getWorkspaceMemberId())
                || "OWNER".equals(actor.getWorkspaceRole()) || "ADMIN".equals(actor.getWorkspaceRole());
        if (manager) {
            return new Scope(project, actor, true, assignees);
        }
        String permission = entities.createQuery("""
                SELECT participant.permissionLevel FROM ProjectMember participant
                WHERE participant.projectId = :projectId AND participant.workspaceMemberId = :memberId
                  AND participant.isActive = TRUE
                """, String.class).setParameter("projectId", project.getProjectId())
                .setParameter("memberId", actor.getWorkspaceMemberId()).getResultList().stream().findFirst()
                .orElseThrow(() -> new ApiException(ApiErrorCode.FORBIDDEN_PROJECT_ACCESS));
        return new Scope(project, actor, "EDIT".equals(permission), assignees);
    }

    private static void requireProject(VideoProject project) {
        if (project == null || project.getDeletedAt() != null || project.getWorkspace().isDeleted()) {
            throw new ApiException(ApiErrorCode.PROJECT_NOT_FOUND);
        }
    }

    record Scope(VideoProject project, WorkspaceMember actor, boolean editor, Map<Long, ProjectMember> assignees) {
    }
}
