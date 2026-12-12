package com.yms.project.repository;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.yms.project.dto.ProjectMemberCandidate;
import com.yms.project.dto.ProjectMemberHistoryItem;
import com.yms.project.dto.ProjectMemberItem;
import com.yms.project.entity.ProjectMember;
import com.yms.project.entity.ProjectMemberHistory;
import com.yms.project.entity.ProjectOwnerHistory;
import com.yms.project.entity.VideoProject;
import com.yms.user.entity.User;
import com.yms.user.entity.UserRoleName;
import com.yms.workspace.entity.WorkspaceMember;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;

/** 프로젝트 참여 화면의 현재 정보와 감사 이력을 읽습니다. */
@Repository
public class ProjectMemberQueries {
    private static final Map<String, String> LABELS = Map.of(
            "BASELINE", "초기 참여 정보", "JOINED", "프로젝트 참여", "REJOINED", "프로젝트 재참여",
            "PERMISSION_CHANGED", "권한 변경", "LEFT", "참여 종료", "OWNER_ASSIGNED", "프로젝트 소유자 지정",
            "OWNER_RELEASED", "프로젝트 소유자 해제");

    private final EntityManager entities;

    /** 사용자 정보와 이력 조회를 수행할 영속성 컨텍스트를 받습니다. */
    public ProjectMemberQueries(EntityManager entities) {
        this.entities = entities;
    }

    /** 소유자 우선 정렬과 필터를 적용한 현재 및 종료 참여자 항목을 반환합니다. */
    public List<ProjectMemberItem> members(VideoProject project, Boolean active, String permission) {
        List<Object[]> rows = entities.createQuery("""
                SELECT pm, wm, u FROM ProjectMember pm JOIN pm.workspaceMember wm JOIN wm.user u
                WHERE pm.projectId = :projectId AND (:active IS NULL OR pm.isActive = :active)
                  AND (:permission IS NULL OR pm.permissionLevel = :permission)
                ORDER BY CASE WHEN pm.workspaceMemberId = :ownerMemberId THEN 0 ELSE 1 END,
                  u.name, pm.projectMemberId
                """, Object[].class).setParameter("projectId", project.getProjectId()).setParameter("active", active)
                .setParameter("permission", permission).setParameter("ownerMemberId", project.getOwnerMemberId())
                .getResultList();
        Map<Long, List<UserRoleName>> roles = roles(rows.stream().map(row -> ((User) row[2]).getUserId()).toList());
        Map<Long, Long> tasks = incompleteCounts(project.getProjectId());
        return rows.stream().map(row -> {
            ProjectMember member = (ProjectMember) row[0];
            WorkspaceMember workspaceMember = (WorkspaceMember) row[1];
            User user = (User) row[2];
            return new ProjectMemberItem(member.getProjectMemberId(), workspaceMember.getWorkspaceMemberId(),
                    user.getUserId(), user.getName(), user.getEmail(), roles.getOrDefault(user.getUserId(), List.of()),
                    member.getPermissionLevel(), member.isActive(),
                    workspaceMember.getWorkspaceMemberId().equals(project.getOwnerMemberId()),
                    workspaceMember.getStatus(), member.getJoinedAt(), member.getLeftAt(),
                    tasks.getOrDefault(member.getProjectMemberId(), 0L));
        }).toList();
    }

    /** 처음 추가 또는 재참여 가능한 활성 제작팀 멤버를 반환합니다. */
    public List<ProjectMemberCandidate> candidates(VideoProject project) {
        List<Object[]> rows = entities.createQuery("""
                SELECT wm.workspaceMemberId, u, pm.projectMemberId
                FROM WorkspaceMember wm JOIN wm.user u
                LEFT JOIN ProjectMember pm ON pm.workspaceMemberId = wm.workspaceMemberId AND pm.projectId = :projectId
                WHERE wm.workspaceId = :workspaceId AND wm.status = 'ACTIVE'
                  AND (pm.projectMemberId IS NULL OR pm.isActive = false)
                ORDER BY u.name, wm.workspaceMemberId
                """, Object[].class).setParameter("projectId", project.getProjectId())
                .setParameter("workspaceId", project.getWorkspaceId()).getResultList();
        Map<Long, List<UserRoleName>> roles = roles(rows.stream().map(row -> ((User) row[1]).getUserId()).toList());
        Map<Long, Long> tasks = incompleteCounts(project.getProjectId());
        return rows.stream().map(row -> {
            User user = (User) row[1];
            Long projectMemberId = (Long) row[2];
            return new ProjectMemberCandidate((Long) row[0], projectMemberId, user.getName(), user.getEmail(),
                    roles.getOrDefault(user.getUserId(), List.of()), projectMemberId != null,
                    projectMemberId == null ? 0L : tasks.getOrDefault(projectMemberId, 0L));
        }).toList();
    }

    /** 재참여자와 후보자 응답에 사용할 미완료 업무 집계입니다. */
    public Map<Long, Long> incompleteCounts(long projectId) {
        Map<Long, Long> counts = new HashMap<>();
        for (Object[] row : entities.createQuery("""
                SELECT t.assigneeProjectMemberId, COUNT(t.projectTaskId) FROM ProjectTask t
                WHERE t.projectId = :projectId AND t.deletedAt IS NULL AND t.status <> 'COMPLETED'
                GROUP BY t.assigneeProjectMemberId
                """, Object[].class).setParameter("projectId", projectId).getResultList()) {
            counts.put((Long) row[0], (Long) row[1]);
        }
        return counts;
    }

    /** 참여 감사 행과 소유권 감사 행을 명세의 표시 순서로 결합합니다. */
    public List<ProjectMemberHistoryItem> histories(long projectId, long projectMemberId) {
        List<ProjectMemberHistoryItem> result = new ArrayList<>();
        for (Object[] row : entities.createQuery("""
                SELECT h, u.name FROM ProjectMemberHistory h LEFT JOIN h.changedByMember actor LEFT JOIN actor.user u
                WHERE h.projectMemberId = :memberId
                """, Object[].class).setParameter("memberId", projectMemberId).getResultList()) {
            ProjectMemberHistory history = (ProjectMemberHistory) row[0];
            String event = history.getEventType();
            result.add(new ProjectMemberHistoryItem(history.getProjectMemberHistoryId(), event, LABELS.get(event),
                    history.getFromPermissionLevel(), history.getToPermissionLevel(), history.getChangeSource(),
                    row[1] == null ? "SYSTEM" : (String) row[1], history.getChangedAt()));
        }
        for (Object[] row : entities.createQuery("""
                SELECT h, u.name FROM ProjectOwnerHistory h JOIN h.changedByMember actor JOIN actor.user u
                WHERE h.projectId = :projectId AND (h.fromProjectMemberId = :memberId OR h.toProjectMemberId = :memberId)
                """, Object[].class).setParameter("projectId", projectId).setParameter("memberId", projectMemberId)
                .getResultList()) {
            ProjectOwnerHistory history = (ProjectOwnerHistory) row[0];
            String event = history.getToProjectMemberId() == projectMemberId ? "OWNER_ASSIGNED" : "OWNER_RELEASED";
            result.add(new ProjectMemberHistoryItem(history.getProjectOwnerHistoryId(), event, LABELS.get(event),
                    "EDIT", "EDIT", "PROJECT_MEMBER_MANAGEMENT", (String) row[1], history.getChangedAt()));
        }
        result.sort(Comparator.comparing(ProjectMemberHistoryItem::changedAt).reversed()
                .thenComparing(ProjectMemberHistoryItem::eventType)
                .thenComparing(Comparator.comparingLong(ProjectMemberHistoryItem::historyId).reversed()));
        return List.copyOf(result);
    }

    /** 최신 소유자와 담당 채널의 표기 이름을 별개 조회로 얻습니다. */
    public ProjectLabels labels(VideoProject project) {
        Object[] row = entities.createQuery("""
                SELECT c.name, u.name FROM Channel c, WorkspaceMember m JOIN m.user u
                WHERE c.channelId = :channelId AND m.workspaceMemberId = :ownerMemberId
                """, Object[].class).setParameter("channelId", project.getChannelId())
                .setParameter("ownerMemberId", project.getOwnerMemberId()).getSingleResult();
        return new ProjectLabels((String) row[0], (String) row[1]);
    }

    private Map<Long, List<UserRoleName>> roles(List<Long> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, EnumSet<UserRoleName>> assigned = new HashMap<>();
        for (Object[] row : entities.createQuery("""
                SELECT r.userId, r.roleName FROM UserRole r WHERE r.userId IN :userIds AND r.isActive = true
                """, Object[].class).setParameter("userIds", userIds).getResultList()) {
            assigned.computeIfAbsent((Long) row[0], key -> EnumSet.noneOf(UserRoleName.class))
                    .add((UserRoleName) row[1]);
        }
        Map<Long, List<UserRoleName>> roles = new HashMap<>();
        assigned.forEach((userId, values) -> roles.put(userId, List.copyOf(values)));
        return roles;
    }

    /** 참여 목록 상단에 표시하는 채널 및 소유자의 현재 이름입니다. */
    public record ProjectLabels(String channelName, String ownerName) {
    }
}
