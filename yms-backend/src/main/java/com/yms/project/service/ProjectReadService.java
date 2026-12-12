package com.yms.project.service;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.response.PageResponse;
import com.yms._core.security.ResourceAccessGuard;
import com.yms.channel.service.ProjectChannelAccess;
import com.yms.finance.service.ProjectFinancialReadService;
import com.yms.finance.service.ProjectFinancialReadService.ProjectAmounts;
import com.yms.project.dto.ProjectViews.Detail;
import com.yms.project.dto.ProjectViews.FilterOptions;
import com.yms.project.dto.ProjectViews.GroupOption;
import com.yms.project.dto.ProjectViews.Info;
import com.yms.project.dto.ProjectViews.ListItem;
import com.yms.project.dto.ProjectViews.StatusEntry;
import com.yms.project.entity.VideoProject;
import com.yms.video.service.VideoContentReadService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 프로젝트 탐색과 상세 읽기를 권한, 제작팀 범위와 화면 계약에 맞춰 제공합니다. */
@Service
public class ProjectReadService {
    private static final Set<String> STATUSES = Set.of("ALL", "PLANNING", "EDITING", "REVIEW", "UPLOADED", "CANCELLED");
    private static final Set<String> VIEWS = Set.of("ACTIVE", "ARCHIVED", "ALL");
    private static final String PARTICIPATION = """
             AND EXISTS (SELECT pm.projectMemberId FROM ProjectMember pm JOIN pm.workspaceMember wm
               WHERE pm.projectId = p.projectId AND pm.isActive = true AND wm.status = 'ACTIVE' AND wm.userId = :userId)
            """;
    private final EntityManager entities;
    private final ResourceAccessGuard access;
    private final ProjectMembershipService members;
    private final ProjectChannelAccess channels;
    private final ProjectFinancialReadService finance;
    private final VideoContentReadService videos;

    /** 프로젝트의 공개 보기를 구성하는 서로 다른 도메인의 읽기 계약을 받습니다. */
    public ProjectReadService(EntityManager entities, ResourceAccessGuard access, ProjectMembershipService members,
            ProjectChannelAccess channels, ProjectFinancialReadService finance, VideoContentReadService videos) {
        this.entities = entities;
        this.access = access;
        this.members = members;
        this.channels = channels;
        this.finance = finance;
        this.videos = videos;
    }

    /** 활성 멤버의 역할에 따라 범위를 정하고 동일한 필터에서 목록과 전체 건수를 반환합니다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<ListItem> list(long userId, long workspaceId, ListQuery input) {
        String workspaceRole = access.requireWorkspaceMembership(userId, workspaceId);
        String status = option(input.status(), "ALL", STATUSES);
        String view = option(input.view(), "ACTIVE", VIEWS);
        String participation = option(input.participation(), "ALL", Set.of("ALL", "MINE"));
        String group = option(input.group(), null, Set.of("UNGROUPED"));
        Long channel = optionalPositive(input.channelId());
        Long groupId = optionalPositive(input.projectGroupId());
        if (group != null && groupId != null) {
            throw invalid();
        }
        long requestedPage = boundedPositive(input.page(), 1, Long.MAX_VALUE);
        int size = (int) boundedPositive(input.size(), 6, 100);
        String keyword = input.keyword() == null || input.keyword().isBlank() ? null : pattern(input.keyword().trim());
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("workspaceId", workspaceId);
        StringBuilder condition = new StringBuilder(" WHERE p.workspaceId = :workspaceId AND p.deletedAt IS NULL");
        if (!manager(workspaceRole) || "MINE".equals(participation)) {
            condition.append(PARTICIPATION);
            parameters.put("userId", userId);
        }
        if (!"ALL".equals(status)) {
            condition.append(" AND p.status = :status");
            parameters.put("status", status);
        }
        if (channel != null) {
            condition.append(" AND p.channelId = :channelId");
            parameters.put("channelId", channel);
        }
        if (groupId != null) {
            condition.append(" AND p.projectGroupId = :groupId");
            parameters.put("groupId", groupId);
        } else if (group != null) {
            condition.append(" AND p.projectGroupId IS NULL");
        }
        if (!"ALL".equals(view)) {
            condition.append("ACTIVE".equals(view) ? " AND p.archivedAt IS NULL" : " AND p.archivedAt IS NOT NULL");
        }
        if (keyword != null) {
            condition.append(" AND (LOWER(p.title) LIKE :keyword ESCAPE '!' OR LOWER(p.content) LIKE :keyword ESCAPE '!')");
            parameters.put("keyword", keyword);
        }
        Long count = bind(entities.createQuery("SELECT COUNT(p) FROM VideoProject p" + condition, Long.class), parameters)
                .getSingleResult();
        PageResponse.Window window = PageResponse.window(requestedPage, size, count, PageResponse.Numbering.ONE_BASED);
        if (count == 0) {
            return window.response(List.of());
        }
        List<VideoProject> page = bind(entities.createQuery("""
                SELECT p FROM VideoProject p JOIN FETCH p.channel LEFT JOIN FETCH p.projectGroup
                JOIN FETCH p.ownerMember owner JOIN FETCH owner.user
                """ + condition + " ORDER BY p.updatedAt DESC, p.projectId DESC", VideoProject.class), parameters)
                .setFirstResult(Math.toIntExact(window.offset())).setMaxResults(window.pageSize()).getResultList();
        List<Long> projectIds = page.stream().map(VideoProject::getProjectId).toList();
        Map<Long, TaskCounts> counts = taskCounts(projectIds);
        Map<Long, String> permissions = permissions(userId, projectIds);
        return window.response(page.stream().map(p -> listItem(p, userId, workspaceRole,
                counts.getOrDefault(p.getProjectId(), TaskCounts.ZERO), permissions.get(p.getProjectId()))).toList());
    }

    /** 일반 멤버에게는 활성 참여 프로젝트에서 조회할 수 있는 그룹만 제공합니다. */
    @Transactional(readOnly = true)
    public FilterOptions filterOptions(long userId, long workspaceId) {
        String role = access.requireWorkspaceMembership(userId, workspaceId);
        String fields = "SELECT g.projectGroupId, g.name FROM ProjectGroup g WHERE g.workspaceId = :workspaceId";
        String eligibility = manager(role) ? "" : """
                 AND EXISTS (SELECT pm.projectMemberId FROM ProjectMember pm JOIN pm.project p JOIN pm.workspaceMember wm
                    WHERE p.projectGroupId = g.projectGroupId AND pm.isActive = true AND wm.userId = :userId
                      AND wm.status = 'ACTIVE' AND p.deletedAt IS NULL)
                """;
        TypedQuery<Object[]> query = entities.createQuery(fields + eligibility + " ORDER BY g.projectGroupId", Object[].class)
                .setParameter("workspaceId", workspaceId);
        if (!manager(role)) {
            query.setParameter("userId", userId);
        }
        return new FilterOptions(query.getResultList().stream().map(row -> new GroupOption((Long) row[0], (String) row[1])).toList());
    }

    /** 접근 가능한 프로젝트의 상태를 읽으며 채팅 읽음 위치는 변경하지 않습니다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Detail detail(long userId, long projectId) {
        access.requireProjectRead(userId, projectId);
        VideoProject project = entities.find(VideoProject.class, projectId);
        return response(userId, project);
    }

    /** 접근을 이미 확인한 트랜잭션에서 프로젝트 쓰기 성공 응답을 구성합니다. */
    @Transactional(readOnly = true)
    public Detail response(long userId, VideoProject project) {
        long projectId = project.getProjectId();
        String role = access.requireWorkspaceMembership(userId, project.getWorkspaceId());
        TaskCounts count = taskCounts(List.of(projectId)).getOrDefault(projectId, TaskCounts.ZERO);
        ProjectAmounts amounts = manager(role) ? finance.totals(List.of(projectId)).getOrDefault(projectId, ProjectAmounts.empty()) : null;
        String ownerName = entities.createQuery("""
                SELECT u.name FROM WorkspaceMember wm JOIN wm.user u WHERE wm.workspaceMemberId = :memberId
                """, String.class).setParameter("memberId", project.getOwnerMemberId()).getSingleResult();
        String group = project.getProjectGroupId() == null ? null : entities.createQuery("""
                SELECT g.name FROM ProjectGroup g WHERE g.projectGroupId = :groupId
                """, String.class).setParameter("groupId", project.getProjectGroupId()).getSingleResult();
        Info info = new Info(projectId, project.getWorkspaceId(), project.getVersion(), project.getTitle(),
                project.getContent(), project.getChannelId(), channels.name(project.getChannelId()), project.getProjectGroupId(),
                group, project.getOwnerMemberId(), ownerName, project.getDefaultVideoType(), project.getStatus(),
                project.getDueDate(), project.getPlannedUploadDate(), project.getArchivedAt() != null, project.getArchivedAt(),
                project.getUpdatedAt(), count.total(), count.completed(),
                amounts == null ? null : amounts.workerAmount().setScale(2).toPlainString(),
                amounts == null ? null : amounts.directExpenseAmount().setScale(2).toPlainString(),
                amounts == null ? null : amounts.directRevenueAmount().setScale(2).toPlainString());
        List<StatusEntry> history = entities.createQuery("""
                SELECT h.fromStatus, h.toStatus, u.name, h.changedAt
                FROM ProjectStatusHistory h JOIN h.changedByMember changer JOIN changer.user u
                WHERE h.projectId = :projectId ORDER BY h.changedAt, h.projectStatusHistoryId
                """, Object[].class).setParameter("projectId", projectId).getResultList().stream()
                .map(row -> new StatusEntry((String) row[0], (String) row[1], (String) row[2], (Instant) row[3]))
                .toList();
        return new Detail(permissions(userId, List.of(projectId)).get(projectId), role, info, members.activeMembers(projectId),
                history, videos.forProject(userId, project.getWorkspaceId(), projectId, manager(role)));
    }

    private Map<Long, TaskCounts> taskCounts(List<Long> ids) {
        Map<Long, TaskCounts> counts = new HashMap<>();
        entities.createQuery("""
                SELECT t.projectId, COUNT(t.projectTaskId), COUNT(CASE WHEN t.status = 'COMPLETED' THEN 1 ELSE NULL END)
                FROM ProjectTask t WHERE t.projectId IN :ids AND t.deletedAt IS NULL GROUP BY t.projectId
                """, Object[].class).setParameter("ids", ids).getResultList().forEach(row -> counts.put((Long) row[0],
                new TaskCounts(((Number) row[1]).longValue(), ((Number) row[2]).longValue())));
        return counts;
    }

    private Map<Long, String> permissions(long userId, List<Long> ids) {
        Map<Long, String> result = new HashMap<>();
        entities.createQuery("""
                SELECT pm.projectId, pm.permissionLevel FROM ProjectMember pm JOIN pm.workspaceMember wm
                WHERE pm.projectId IN :ids AND pm.isActive = true AND wm.status = 'ACTIVE' AND wm.userId = :userId
                """, Object[].class).setParameter("ids", ids).setParameter("userId", userId).getResultList()
                .forEach(row -> result.put((Long) row[0], (String) row[1]));
        return result;
    }

    private static ListItem listItem(VideoProject p, long userId, String workspaceRole, TaskCounts count, String permission) {
        String role;
        if (permission == null) {
            role = "WORKSPACE_" + workspaceRole;
        } else if (p.getOwnerMember().getUserId() == userId) {
            role = "PROJECT_OWNER";
        } else {
            role = "EDIT".equals(permission) ? "PROJECT_EDITOR" : "PROJECT_VIEWER";
        }
        return new ListItem(p.getProjectId(), p.getChannelId(), p.getTitle(), p.getChannel().getName(),
                p.getOwnerMember().getUser().getName(), p.getContent(), p.getProjectGroup() == null ? null : p.getProjectGroup().getName(),
                p.getProjectGroupId(), p.getDefaultVideoType(), p.getStatus(), p.getDueDate(), p.getPlannedUploadDate(),
                p.getArchivedAt(), p.getUpdatedAt(), p.getVersion(), count.total(), count.completed(), permission != null, role);
    }

    private static <T> TypedQuery<T> bind(TypedQuery<T> query, Map<String, Object> parameters) {
        parameters.forEach(query::setParameter);
        return query;
    }

    private static String option(String value, String defaultValue, Set<String> allowed) {
        if (value == null) {
            return defaultValue;
        }
        if (!allowed.contains(value)) {
            throw invalid();
        }
        return value;
    }

    private static Long optionalPositive(String value) {
        return value == null ? null : boundedPositive(value, 1, Long.MAX_VALUE);
    }

    private static long boundedPositive(String raw, long defaultValue, long upper) {
        if (raw == null) {
            return defaultValue;
        }
        try {
            long value = Long.parseLong(raw);
            if (value > 0 && value <= upper) {
                return value;
            }
        } catch (NumberFormatException invalid) {
            throw invalid();
        }
        throw invalid();
    }

    private static String pattern(String keyword) {
        return "%" + keyword.toLowerCase(Locale.ROOT).replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    private static boolean manager(String role) {
        return "OWNER".equals(role) || "ADMIN".equals(role);
    }

    private static ApiException invalid() {
        return new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
    }

    /** 필수 검증과 기본값 처리를 위해 원래 Query 값을 전달합니다. */
    public record ListQuery(String status, String channelId, String projectGroupId, String group, String participation,
                            String view, String keyword, String page, String size) {
    }

    private record TaskCounts(long total, long completed) {
        private static final TaskCounts ZERO = new TaskCounts(0, 0);
    }
}
