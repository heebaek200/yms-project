package com.yms.workspace.repository;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.yms._core.response.PageResponse;
import com.yms.user.entity.User;
import com.yms.user.entity.UserRoleName;
import com.yms.workspace.dto.WorkspaceMemberFilter;
import com.yms.workspace.dto.WorkspaceMemberPage;
import com.yms.workspace.dto.WorkspaceMemberView;
import com.yms.workspace.entity.WorkspaceMember;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.springframework.stereotype.Repository;

/** 멤버 관리용 검색과 페이지별 파생 데이터를 조회합니다. */
@Repository
public class WorkspaceMemberQueries {
    private static final String FILTERS = """
            WHERE m.workspaceId = :workspaceId
              AND (:status IS NULL OR m.status = :status)
              AND (:workspaceRole IS NULL OR m.workspaceRole = :workspaceRole)
              AND (:memberId IS NULL OR m.workspaceMemberId = :memberId)
              AND (:keyword IS NULL OR LOWER(u.name) LIKE :keyword ESCAPE '!' OR LOWER(u.email) LIKE :keyword ESCAPE '!')
              AND (:professional IS NULL OR EXISTS (
                SELECT r.userRoleId FROM UserRole r WHERE r.userId = m.userId
                  AND r.isActive = true AND r.roleName = :professional
              ))
            """;

    private final EntityManager entities;

    /** JPQL 조회를 실행할 영속성 컨텍스트를 받습니다. */
    public WorkspaceMemberQueries(EntityManager entities) {
        this.entities = entities;
    }

    /** 접근이 확인된 제작팀의 모든 필터를 적용해 최종 페이지를 반환합니다. */
    public WorkspaceMemberPage find(long workspaceId, WorkspaceMemberFilter filter) {
        long total = bind(entities.createQuery("SELECT COUNT(m.workspaceMemberId) FROM WorkspaceMember m JOIN m.user u "
                + FILTERS, Long.class), workspaceId, filter).getSingleResult();
        PageResponse.Window window = PageResponse.window(filter.page(), filter.size(), total,
                PageResponse.Numbering.ONE_BASED);
        if (total == 0) {
            return new WorkspaceMemberPage(List.of(), 0L, window.page(), window.pageSize());
        }
        List<WorkspaceMember> members = bind(entities.createQuery(
                "SELECT m FROM WorkspaceMember m JOIN FETCH m.user u " + FILTERS + " ORDER BY m.workspaceMemberId",
                WorkspaceMember.class), workspaceId, filter).setFirstResult(Math.toIntExact(window.offset()))
                .setMaxResults(window.pageSize()).getResultList();
        return new WorkspaceMemberPage(views(workspaceId, members), total, window.page(), window.pageSize());
    }

    /** 상태 변경을 마친 멤버의 최신 응답을 구성합니다. */
    public WorkspaceMemberView view(WorkspaceMember member) {
        return views(member.getWorkspaceId(), List.of(member)).getFirst();
    }

    private List<WorkspaceMemberView> views(long workspaceId, List<WorkspaceMember> members) {
        if (members.isEmpty()) {
            return List.of();
        }
        Map<Long, EnumSet<UserRoleName>> roles = new HashMap<>();
        List<Long> userIds = members.stream().map(WorkspaceMember::getUserId).toList();
        for (Object[] row : entities.createQuery("""
                SELECT r.userId, r.roleName FROM UserRole r WHERE r.userId IN :userIds AND r.isActive = true
                """, Object[].class).setParameter("userIds", userIds).getResultList()) {
            roles.computeIfAbsent((Long) row[0], key -> EnumSet.noneOf(UserRoleName.class)).add((UserRoleName) row[1]);
        }
        Map<Long, Long> owned = new HashMap<>();
        List<Long> memberIds = members.stream().map(WorkspaceMember::getWorkspaceMemberId).toList();
        for (Object[] row : entities.createQuery("""
                SELECT p.ownerMemberId, COUNT(p.projectId) FROM VideoProject p
                WHERE p.workspaceId = :workspaceId AND p.ownerMemberId IN :memberIds AND p.deletedAt IS NULL
                GROUP BY p.ownerMemberId
                """, Object[].class).setParameter("workspaceId", workspaceId).setParameter("memberIds", memberIds)
                .getResultList()) {
            owned.put((Long) row[0], (Long) row[1]);
        }
        return members.stream().map(member -> {
            User user = member.getUser();
            EnumSet<UserRoleName> assigned = roles.get(member.getUserId());
            return new WorkspaceMemberView(member.getWorkspaceMemberId(), member.getUserId(), user.getName(),
                    user.getEmail(), assigned == null ? List.of() : List.copyOf(assigned), member.getWorkspaceRole(),
                    member.getStatus(), member.getJoinedAt(), member.getLeftAt(),
                    owned.getOrDefault(member.getWorkspaceMemberId(), 0L));
        }).toList();
    }

    private static <T> TypedQuery<T> bind(TypedQuery<T> query, long workspaceId, WorkspaceMemberFilter filter) {
        return query.setParameter("workspaceId", workspaceId).setParameter("status", filter.status())
                .setParameter("workspaceRole", filter.workspaceRole()).setParameter("memberId", filter.workspaceMemberId())
                .setParameter("keyword", filter.keywordPattern()).setParameter("professional", filter.professionalRole());
    }
}
