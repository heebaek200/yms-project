package com.yms.workspace.service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.task.service.TaskTypeService;
import com.yms.workspace.dto.WorkspaceDetail;
import com.yms.workspace.dto.WorkspaceListItem;
import com.yms.workspace.entity.Workspace;
import com.yms.workspace.entity.WorkspaceMember;
import com.yms.workspace.repository.WorkspaceMemberRepository;
import com.yms.workspace.repository.WorkspaceRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 제작팀 설정과 현재 사용자의 참여 목록을 관리합니다. */
@Service
public class WorkspaceService {
    private final EntityManager entities;
    private final WorkspaceRepository workspaces;
    private final WorkspaceMemberRepository members;
    private final WorkspaceMemberAccess access;
    private final TaskTypeService taskTypes;
    private final Clock clock;

    /** 제작팀 변경과 기본 작업 종류 등록에 필요한 저장소 및 서비스를 받습니다. */
    public WorkspaceService(EntityManager entities, WorkspaceRepository workspaces, WorkspaceMemberRepository members,
            WorkspaceMemberAccess access, TaskTypeService taskTypes, Clock clock) {
        this.entities = entities;
        this.workspaces = workspaces;
        this.members = members;
        this.access = access;
        this.taskTypes = taskTypes;
        this.clock = clock;
    }

    /** 현재 활성 멤버인 제작팀과 활성 참여 프로젝트 수를 ID 순서로 반환합니다. */
    @Transactional(readOnly = true)
    public List<WorkspaceListItem> list(long userId) {
        List<WorkspaceMember> active = entities.createQuery("""
                SELECT m FROM WorkspaceMember m JOIN FETCH m.workspace w
                WHERE m.userId = :userId AND m.status = 'ACTIVE' AND w.isDeleted = false
                ORDER BY m.workspaceId
                """, WorkspaceMember.class).setParameter("userId", userId).getResultList();
        if (active.isEmpty()) {
            return List.of();
        }
        List<Long> memberships = active.stream().map(WorkspaceMember::getWorkspaceMemberId).toList();
        Map<Long, Long> count = activeProjectCounts(memberships);
        return active.stream().map(member -> new WorkspaceListItem(member.getWorkspaceId(),
                member.getWorkspace().getName(), member.getWorkspaceRole(),
                count.getOrDefault(member.getWorkspaceMemberId(), 0L))).toList();
    }

    /** 제작팀, 생성자의 OWNER 멤버십과 기본 작업 종류를 함께 등록합니다. */
    @Transactional
    public WorkspaceListItem create(long userId, String name, String description) {
        Instant now = now();
        Workspace workspace = workspaces.save(new Workspace(name, description, userId, now));
        long workspaceId = workspace.getWorkspaceId();
        members.save(new WorkspaceMember(workspaceId, userId, "OWNER", userId, now));
        taskTypes.provisionDefaults(workspaceId, userId);
        return new WorkspaceListItem(workspaceId, workspace.getName(), "OWNER", 0L);
    }

    /** 해당 제작팀의 활성 멤버에게 제작팀 설정과 자신의 멤버십을 반환합니다. */
    @Transactional(readOnly = true)
    public WorkspaceDetail get(long userId, long workspaceId) {
        WorkspaceMember member = entities.createQuery("""
                SELECT m FROM WorkspaceMember m JOIN FETCH m.workspace w
                WHERE m.workspaceId = :workspaceId AND m.userId = :userId
                  AND m.status = 'ACTIVE' AND w.isDeleted = false
                """, WorkspaceMember.class).setParameter("workspaceId", workspaceId).setParameter("userId", userId)
                .getResultList().stream().findFirst()
                .orElseThrow(() -> new ApiException(ApiErrorCode.FORBIDDEN_WORKSPACE_ACCESS));
        return detail(member, member.getWorkspace());
    }

    /** 관리 멤버십과 제작팀 설정을 잠근 뒤 제출된 필드를 변경합니다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public WorkspaceDetail edit(long userId, long workspaceId, String name, boolean descriptionProvided,
            String description) {
        long memberId = access.requireAdminForWrite(userId, workspaceId);
        Workspace workspace = entities.find(Workspace.class, workspaceId, LockModeType.PESSIMISTIC_WRITE);
        if (workspace == null || workspace.isDeleted()) {
            throw new ApiException(ApiErrorCode.FORBIDDEN_WORKSPACE_ACCESS);
        }
        workspace.edit(name, descriptionProvided, description, userId, now());
        return detail(entities.find(WorkspaceMember.class, memberId), workspace);
    }

    private WorkspaceDetail detail(WorkspaceMember member, Workspace workspace) {
        long id = member.getWorkspaceMemberId();
        long count = activeProjectCounts(List.of(id)).getOrDefault(id, 0L);
        return new WorkspaceDetail(workspace.getWorkspaceId(), workspace.getName(), member.getWorkspaceRole(), count,
                workspace.getDescription(), id);
    }

    private Map<Long, Long> activeProjectCounts(List<Long> memberships) {
        Map<Long, Long> counts = new HashMap<>();
        for (Object[] row : entities.createQuery("""
                SELECT pm.workspaceMemberId, COUNT(p.projectId)
                FROM ProjectMember pm JOIN pm.project p
                WHERE pm.workspaceMemberId IN :memberships AND pm.isActive = true
                  AND p.archivedAt IS NULL AND p.deletedAt IS NULL AND p.status IN ('PLANNING', 'EDITING', 'REVIEW')
                GROUP BY pm.workspaceMemberId
                """, Object[].class).setParameter("memberships", memberships).getResultList()) {
            counts.put((Long) row[0], (Long) row[1]);
        }
        return counts;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }
}
