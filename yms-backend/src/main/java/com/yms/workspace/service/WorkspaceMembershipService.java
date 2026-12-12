package com.yms.workspace.service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.security.ResourceAccessGuard;
import com.yms.project.service.ProjectWorkspaceDepartureService;
import com.yms.project.service.ProjectWorkspaceDepartureService.DepartureProjects;
import com.yms.workspace.dto.WorkspaceDepartureImpact;
import com.yms.workspace.dto.WorkspaceDepartureImpact.OwnedProject;
import com.yms.workspace.dto.WorkspaceMemberFilter;
import com.yms.workspace.dto.WorkspaceMemberPage;
import com.yms.workspace.dto.WorkspaceMemberView;
import com.yms.workspace.entity.WorkspaceMember;
import com.yms.workspace.repository.WorkspaceMemberQueries;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 제작팀 멤버 검색, 조직 권한 변경 및 접근 종료를 처리합니다. */
@Service
public class WorkspaceMembershipService {
    private final EntityManager entities;
    private final ResourceAccessGuard access;
    private final WorkspaceMemberQueries queries;
    private final ProjectWorkspaceDepartureService projects;
    private final Clock clock;

    /** 접근 검증과 멤버 이력, 프로젝트 접근 종료에 필요한 서비스를 받습니다. */
    public WorkspaceMembershipService(EntityManager entities, ResourceAccessGuard access, WorkspaceMemberQueries queries,
            ProjectWorkspaceDepartureService projects, Clock clock) {
        this.entities = entities;
        this.access = access;
        this.queries = queries;
        this.projects = projects;
        this.clock = clock;
    }

    /** 활성 관리자에게 요청한 범위의 제작팀 멤버 페이지를 반환합니다. */
    @Transactional(readOnly = true)
    public WorkspaceMemberPage list(long userId, long workspaceId, WorkspaceMemberFilter filter) {
        access.requireWorkspaceAdmin(userId, workspaceId);
        return queries.find(workspaceId, filter);
    }

    /** 본인 또는 제외 권한이 있는 관리자에게 조직 접근 종료 전 파생 영향을 반환합니다. */
    @Transactional(readOnly = true)
    public WorkspaceDepartureImpact impact(long userId, long workspaceId, long targetMemberId) {
        access.requireWorkspaceMembership(userId, workspaceId);
        WorkspaceMember requester = entities.createQuery("""
                SELECT m FROM WorkspaceMember m WHERE m.workspaceId = :workspaceId AND m.userId = :userId
                  AND m.status = 'ACTIVE'
                """, WorkspaceMember.class).setParameter("workspaceId", workspaceId).setParameter("userId", userId)
                .getResultList().stream().findFirst()
                .orElseThrow(() -> new ApiException(ApiErrorCode.FORBIDDEN_WORKSPACE_ACCESS));
        if (!canManage(requester) && requester.getWorkspaceMemberId() != targetMemberId) {
            throw forbiddenManagement();
        }
        WorkspaceMember target = entities.createQuery("""
                SELECT m FROM WorkspaceMember m WHERE m.workspaceId = :workspaceId
                  AND m.workspaceMemberId = :target AND m.status = 'ACTIVE'
                """, WorkspaceMember.class).setParameter("workspaceId", workspaceId).setParameter("target", targetMemberId)
                .getResultList().stream().findFirst().orElseThrow(WorkspaceMembershipService::missingMember);
        if (target.getUserId() != userId && !canRemove(requester, target)) {
            throw forbiddenManagement();
        }
        DepartureProjects impact = projects.impact(workspaceId, targetMemberId);
        List<OwnedProject> owned = impact.owned().stream().map(project -> new OwnedProject(project.projectId(),
                project.title(), project.status(), project.archived(), project.candidates())).toList();
        boolean lastOwner = isOwner(target) && countActiveOwners(workspaceId) == 1;
        return new WorkspaceDepartureImpact(targetMemberId, lastOwner, owned, impact.activeParticipations(),
                impact.incompleteAssignments());
    }

    /** 현재 OWNER가 활성 멤버의 권한을 바꿀 때 마지막 OWNER를 보호합니다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public WorkspaceMemberView changeRole(long userId, long workspaceId, long targetMemberId, String role) {
        List<WorkspaceMember> locked = lockMembers(workspaceId, userId, targetMemberId);
        WorkspaceMember requester = requester(locked, userId, false);
        if (!isOwner(requester)) {
            throw forbiddenManagement();
        }
        WorkspaceMember target = target(locked, targetMemberId);
        if (!"OWNER".equals(role)) {
            requireOtherOwner(workspaceId, target);
        }
        target.changeRole(role, userId, now());
        return queries.view(target);
    }

    /** 관리자가 다른 활성 멤버를 제외하고 해당 프로젝트 참여를 함께 종료합니다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public WorkspaceMemberView remove(long userId, long workspaceId, long targetMemberId) {
        List<WorkspaceMember> locked = lockMembers(workspaceId, userId, targetMemberId);
        WorkspaceMember requester = requester(locked, userId, false);
        if (!canManage(requester) || requester.getWorkspaceMemberId() == targetMemberId) {
            throw forbiddenManagement();
        }
        WorkspaceMember target = target(locked, targetMemberId);
        if (!canRemove(requester, target)) {
            throw forbiddenManagement();
        }
        requireOtherOwner(workspaceId, target);
        return depart(workspaceId, requester, target, false);
    }

    /** 현재 사용자의 활성 멤버십을 탈퇴 상태로 변경하고 프로젝트 참여도 종료합니다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public WorkspaceMemberView leave(long userId, long workspaceId) {
        List<WorkspaceMember> locked = lockMembers(workspaceId, userId, null);
        WorkspaceMember requester = requester(locked, userId, true);
        requireOtherOwner(workspaceId, requester);
        return depart(workspaceId, requester, requester, true);
    }

    private WorkspaceMemberView depart(long workspaceId, WorkspaceMember requester, WorkspaceMember target,
            boolean voluntary) {
        Instant at = now();
        projects.depart(workspaceId, target.getUserId(), target.getWorkspaceMemberId(),
                requester.getWorkspaceMemberId(), at);
        target.depart(voluntary, requester.getUserId(), at);
        return queries.view(target);
    }

    private List<WorkspaceMember> lockMembers(long workspaceId, long userId, Long targetMemberId) {
        boolean available = !entities.createQuery("""
                SELECT w.workspaceId FROM Workspace w WHERE w.workspaceId = :workspaceId AND w.isDeleted = false
                """, Long.class).setParameter("workspaceId", workspaceId).getResultList().isEmpty();
        if (!available) {
            return List.of();
        }
        List<Long> ids = entities.createQuery("""
                SELECT m.workspaceMemberId FROM WorkspaceMember m WHERE m.workspaceId = :workspaceId
                  AND (m.userId = :userId OR m.workspaceMemberId = :target
                    OR (m.workspaceRole = 'OWNER' AND m.status = 'ACTIVE')) ORDER BY m.workspaceMemberId
                """, Long.class).setParameter("workspaceId", workspaceId).setParameter("userId", userId)
                .setParameter("target", targetMemberId).getResultList();
        // 같은 제작팀의 OWNER 변경과 프로젝트 쓰기가 공통 멤버 행부터 같은 순서로 대기하도록 합니다.
        return ids.stream().map(id -> entities.find(WorkspaceMember.class, id, LockModeType.PESSIMISTIC_WRITE))
                .filter(member -> member != null && "ACTIVE".equals(member.getStatus())).toList();
    }

    private long countActiveOwners(long workspaceId) {
        return entities.createQuery("""
                SELECT COUNT(m.workspaceMemberId) FROM WorkspaceMember m
                WHERE m.workspaceId = :workspaceId AND m.workspaceRole = 'OWNER' AND m.status = 'ACTIVE'
                """, Long.class).setParameter("workspaceId", workspaceId).getSingleResult();
    }

    private static WorkspaceMember requester(List<WorkspaceMember> locked, long userId, boolean selfDeparture) {
        return locked.stream().filter(member -> member.getUserId() == userId).findFirst()
                .orElseThrow(() -> selfDeparture ? missingMember() : forbiddenManagement());
    }

    private static WorkspaceMember target(List<WorkspaceMember> locked, long memberId) {
        return locked.stream().filter(member -> member.getWorkspaceMemberId() == memberId).findFirst()
                .orElseThrow(WorkspaceMembershipService::missingMember);
    }

    private static boolean canRemove(WorkspaceMember requester, WorkspaceMember target) {
        return isOwner(requester) || ("ADMIN".equals(requester.getWorkspaceRole())
                && "MEMBER".equals(target.getWorkspaceRole()));
    }

    private void requireOtherOwner(long workspaceId, WorkspaceMember target) {
        if (isOwner(target) && countActiveOwners(workspaceId) <= 1) {
            throw new ApiException(ApiErrorCode.LAST_OWNER_REQUIRED);
        }
    }

    private static boolean canManage(WorkspaceMember member) {
        return isOwner(member) || "ADMIN".equals(member.getWorkspaceRole());
    }

    private static boolean isOwner(WorkspaceMember member) {
        return "OWNER".equals(member.getWorkspaceRole());
    }

    private static ApiException missingMember() {
        return new ApiException(ApiErrorCode.WORKSPACE_MEMBER_NOT_FOUND);
    }

    private static ApiException forbiddenManagement() {
        return new ApiException(ApiErrorCode.FORBIDDEN_WORKSPACE_MEMBER_MANAGEMENT);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }
}
