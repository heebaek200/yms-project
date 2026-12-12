package com.yms.projectgroup.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.response.PageResponse;
import com.yms._core.security.ResourceAccessGuard;
import com.yms.finance.service.ProjectFinancialReadService;
import com.yms.finance.service.ProjectFinancialReadService.ProjectAmounts;
import com.yms.project.entity.VideoProject;
import com.yms.project.service.ProjectGroupProjects;
import com.yms.projectgroup.dto.ProjectGroupCommands.Create;
import com.yms.projectgroup.dto.ProjectGroupCommands.Edit;
import com.yms.projectgroup.dto.ProjectGroupCommands.Filter;
import com.yms.projectgroup.dto.ProjectGroupResponses.Deleted;
import com.yms.projectgroup.dto.ProjectGroupResponses.Detail;
import com.yms.projectgroup.dto.ProjectGroupResponses.Entry;
import com.yms.projectgroup.dto.ProjectGroupResponses.Page;
import com.yms.projectgroup.dto.ProjectGroupResponses.Project;
import com.yms.projectgroup.dto.ProjectGroupResponses.Summary;
import com.yms.projectgroup.entity.ProjectGroup;
import com.yms.projectgroup.repository.ProjectGroupRepository;
import com.yms.workspace.entity.Workspace;
import com.yms.workspace.service.WorkspaceMemberAccess;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.TypedQuery;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 제작팀 그룹 관리와 소속 프로젝트 재무 합계를 제공합니다. */
@Service
public class ProjectGroupService {
    private final EntityManager entities;
    private final ProjectGroupRepository groups;
    private final WorkspaceMemberAccess members;
    private final ResourceAccessGuard access;
    private final ProjectGroupAccess groupAccess;
    private final ProjectGroupProjects projectLinks;
    private final ProjectFinancialReadService financials;
    private final Clock clock;

    /** 그룹 수정 및 재무 집계에 필요한 저장소와 협력 서비스를 받습니다. */
    public ProjectGroupService(EntityManager entities, ProjectGroupRepository groups, WorkspaceMemberAccess members,
            ResourceAccessGuard access, ProjectGroupAccess groupAccess, ProjectGroupProjects projectLinks,
            ProjectFinancialReadService financials, Clock clock) {
        this.entities = entities;
        this.groups = groups;
        this.members = members;
        this.access = access;
        this.groupAccess = groupAccess;
        this.projectLinks = projectLinks;
        this.financials = financials;
        this.clock = clock;
    }

    /** 관리자가 지정한 필터의 그룹을 상태와 서울 기준 일정 순서로 조회합니다. */
    @Transactional(readOnly = true)
    public Page list(long userId, long workspaceId, Filter filter) {
        access.requireWorkspaceAdmin(userId, workspaceId);
        String where = " WHERE g.workspaceId = :workspace"
                + (filter.status() == null ? "" : " AND g.status = :status")
                + (filter.start() == null ? "" : " AND (g.endDate IS NULL OR g.endDate >= :start)")
                + (filter.end() == null ? "" : " AND (g.startDate IS NULL OR g.startDate <= :end)")
                + (filter.keyword() == null ? ""
                        : " AND (LOWER(g.name) LIKE :keyword ESCAPE '!' OR LOWER(g.description) LIKE :keyword ESCAPE '!')");
        long count = bind(entities.createQuery("SELECT COUNT(g) FROM ProjectGroup g" + where, Long.class),
                workspaceId, filter).getSingleResult();
        PageResponse.Window page = PageResponse.window(filter.page(), filter.size(), count, PageResponse.Numbering.ONE_BASED);
        List<ProjectGroup> selected = bind(entities.createQuery("SELECT g FROM ProjectGroup g" + where + " " + """
                ORDER BY CASE g.status WHEN 'ACTIVE' THEN 0 WHEN 'PLANNING' THEN 1 WHEN 'COMPLETED' THEN 2 ELSE 3 END,
                COALESCE(g.startDate, CAST(TIMESTAMPADD(HOUR, 9, g.createdAt) AS LocalDate)) DESC, g.projectGroupId DESC
                """, ProjectGroup.class), workspaceId, filter)
                .setFirstResult(Math.toIntExact(page.offset())).setMaxResults(page.pageSize()).getResultList();
        return new Page(summaries(selected), count, page.page(), page.pageSize());
    }

    /** 비삭제 프로젝트 목록과 삭제 프로젝트의 재무 기여까지 반영한 상세를 조회합니다. */
    @Transactional(readOnly = true)
    public Detail get(long userId, long workspaceId, long groupId) {
        access.requireWorkspaceAdmin(userId, workspaceId);
        return detail(groupAccess.group(workspaceId, groupId, LockModeType.NONE));
    }

    /** 그룹과 검증된 프로젝트들 사이의 연결을 함께 생성합니다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Detail create(long userId, long workspaceId, Create command) {
        long actor = members.requireAdminForWrite(userId, workspaceId);
        lockWorkspace(workspaceId);
        uniqueName(workspaceId, null, command.name());
        validateDates(command.start(), command.end());
        Instant now = now();
        ProjectGroup group = groups.save(new ProjectGroup(workspaceId, command.name(), command.description(),
                command.start(), command.end(), actor, now));
        projectLinks.attach(workspaceId, group.getProjectGroupId(), command.projects(), now);
        return detail(group);
    }

    /** 생략한 값을 유지하면서 그룹 이름, 기간, 설명과 상태를 갱신합니다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Detail edit(long userId, long workspaceId, long groupId, Edit command) {
        members.requireAdminForWrite(userId, workspaceId);
        if (command.name() != null) {
            lockWorkspace(workspaceId);
        }
        ProjectGroup group = groupAccess.group(workspaceId, groupId, LockModeType.PESSIMISTIC_WRITE);
        String name = command.name() == null ? group.getName() : command.name();
        if (command.name() != null) {
            uniqueName(workspaceId, groupId, name);
        }
        LocalDate start = command.startProvided() ? command.start() : group.getStartDate();
        LocalDate end = command.endProvided() ? command.end() : group.getEndDate();
        validateDates(start, end);
        group.edit(name, command.descriptionProvided() ? command.description() : group.getDescription(), start, end,
                command.status() == null ? group.getStatus() : command.status());
        return detail(group);
    }

    /** 열린 그룹에 모든 대상 프로젝트를 버전 검증 후 연결합니다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Detail attach(long userId, long workspaceId, long groupId, Map<Long, Long> expectedVersions) {
        members.requireAdminForWrite(userId, workspaceId);
        ProjectGroup group = groupAccess.group(workspaceId, groupId, LockModeType.PESSIMISTIC_WRITE);
        ProjectGroupAccess.requireOpen(group.getStatus());
        projectLinks.attach(workspaceId, groupId, expectedVersions, now());
        return detail(group);
    }

    /** 소속 프로젝트를 그룹에서 해제하고 프로젝트와 그 재무 기록은 보존합니다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Detail detach(long userId, long workspaceId, long groupId, long projectId, long expectedVersion) {
        members.requireAdminForWrite(userId, workspaceId);
        ProjectGroup group = groupAccess.group(workspaceId, groupId, LockModeType.PESSIMISTIC_WRITE);
        projectLinks.detach(workspaceId, groupId, projectId, expectedVersion, now());
        return detail(group);
    }

    /** 연결 기록과 직접 재무 이력이 하나도 없는 그룹만 삭제합니다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Deleted delete(long userId, long workspaceId, long groupId) {
        members.requireAdminForWrite(userId, workspaceId);
        ProjectGroup group = groupAccess.group(workspaceId, groupId, LockModeType.PESSIMISTIC_WRITE);
        if (count("SELECT COUNT(p) FROM VideoProject p WHERE p.projectGroupId = :groupId", groupId) > 0
                || count("SELECT COUNT(e) FROM Expense e WHERE e.projectGroupId = :groupId", groupId) > 0
                || count("SELECT COUNT(r) FROM Revenue r WHERE r.projectGroupId = :groupId", groupId) > 0) {
            throw new ApiException(ApiErrorCode.PROJECT_GROUP_IN_USE);
        }
        groups.delete(group);
        return new Deleted(groupId);
    }

    private <T> TypedQuery<T> bind(TypedQuery<T> query, long workspaceId, Filter filter) {
        query.setParameter("workspace", workspaceId);
        if (filter.status() != null) {
            query.setParameter("status", filter.status());
        }
        if (filter.start() != null) {
            query.setParameter("start", filter.start());
        }
        if (filter.end() != null) {
            query.setParameter("end", filter.end());
        }
        if (filter.keyword() != null) {
            query.setParameter("keyword", "%" + filter.keyword().toLowerCase(Locale.ROOT)
                    .replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%");
        }
        return query;
    }

    private void lockWorkspace(long workspaceId) {
        // 서로 다른 관리자의 그룹 생성과 이름 변경을 같은 제작팀 행으로 직렬화합니다.
        entities.find(Workspace.class, workspaceId, LockModeType.PESSIMISTIC_WRITE);
    }

    private void uniqueName(long workspaceId, Long currentId, String name) {
        String candidate = nameKey(name);
        for (Object[] row : entities.createQuery("""
                SELECT g.projectGroupId, g.name FROM ProjectGroup g WHERE g.workspaceId = :workspace
                """, Object[].class).setParameter("workspace", workspaceId).getResultList()) {
            if (!row[0].equals(currentId) && candidate.equals(nameKey((String) row[1]))) {
                throw new ApiException(ApiErrorCode.DUPLICATE_PROJECT_GROUP_NAME);
            }
        }
    }

    private static String nameKey(String name) {
        String trimmed = name.trim();
        StringBuilder normalized = new StringBuilder(trimmed.length());
        for (int index = 0; index < trimmed.length(); index++) {
            char character = trimmed.charAt(index);
            normalized.append(character >= 'A' && character <= 'Z' ? (char) (character + 'a' - 'A') : character);
        }
        return normalized.toString();
    }

    private static void validateDates(LocalDate start, LocalDate end) {
        if (start != null && end != null && start.isAfter(end)) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
    }

    private long count(String query, long id) {
        return entities.createQuery(query, Long.class).setParameter("groupId", id).getSingleResult();
    }

    private List<VideoProject> groupProjects(long groupId) {
        return entities.createQuery("""
                SELECT p FROM VideoProject p JOIN FETCH p.channel WHERE p.projectGroupId = :group
                ORDER BY p.projectId
                """, VideoProject.class).setParameter("group", groupId).getResultList();
    }

    private List<Summary> summaries(List<ProjectGroup> selected) {
        if (selected.isEmpty()) {
            return List.of();
        }
        List<Long> ids = selected.stream().map(ProjectGroup::getProjectGroupId).toList();
        Map<Long, Long> counts = new HashMap<>();
        for (Object[] row : entities.createQuery("""
                SELECT p.projectGroupId, COUNT(p) FROM VideoProject p WHERE p.projectGroupId IN :groups
                AND p.deletedAt IS NULL GROUP BY p.projectGroupId
                """, Object[].class).setParameter("groups", ids).getResultList()) {
            counts.put((Long) row[0], (Long) row[1]);
        }
        Map<Long, BigDecimal> wages = groupSums("""
                SELECT p.projectGroupId, SUM(t.workerAmount) FROM ProjectTask t JOIN t.project p
                WHERE p.projectGroupId IN :groups AND t.deletedAt IS NULL GROUP BY p.projectGroupId
                """, ids);
        Map<Long, BigDecimal> projectCosts = groupSums("""
                SELECT p.projectGroupId, SUM(e.amount) FROM Expense e JOIN e.project p
                WHERE p.projectGroupId IN :groups AND e.scopeType = 'PROJECT' AND e.status = 'ACTIVE'
                GROUP BY p.projectGroupId
                """, ids);
        Map<Long, BigDecimal> projectRevenue = groupSums("""
                SELECT p.projectGroupId, SUM(r.amount) FROM Revenue r JOIN r.project p
                WHERE p.projectGroupId IN :groups AND r.scopeType = 'PROJECT' AND r.status = 'ACTIVE'
                GROUP BY p.projectGroupId
                """, ids);
        Map<Long, BigDecimal> costs = directCosts(ids);
        Map<Long, BigDecimal> revenue = directRevenue(ids);
        return selected.stream().map(group -> {
            long id = group.getProjectGroupId();
            BigDecimal totalCost = sum(costs, id).add(sum(wages, id)).add(sum(projectCosts, id));
            return summary(group, counts.getOrDefault(id, 0L), totalCost, sum(revenue, id).add(sum(projectRevenue, id)));
        }).toList();
    }

    private Totals collect(long groupId, List<VideoProject> projects) {
        List<Long> groupIds = List.of(groupId);
        BigDecimal cost = sum(directCosts(groupIds), groupId);
        BigDecimal revenue = sum(directRevenue(groupIds), groupId);
        Map<Long, ProjectAmounts> amounts = financials.totals(projects.stream().map(VideoProject::getProjectId).toList());
        List<Project> visible = new ArrayList<>();
        for (VideoProject project : projects) {
            long id = project.getProjectId();
            ProjectAmounts value = amounts.getOrDefault(id, ProjectAmounts.empty());
            cost = cost.add(value.workerAmount()).add(value.directExpenseAmount());
            revenue = revenue.add(value.directRevenueAmount());
            if (project.getDeletedAt() == null) {
                visible.add(new Project(id, groupId, project.getTitle(), project.getChannel().getName(), project.getStatus(),
                        project.getVersion(), money(value.workerAmount()), money(value.directExpenseAmount()),
                        money(value.directRevenueAmount())));
            }
        }
        return new Totals(cost, revenue, List.copyOf(visible));
    }

    private Map<Long, BigDecimal> groupSums(String query, List<Long> ids) {
        Map<Long, BigDecimal> result = new HashMap<>();
        for (Object[] row : entities.createQuery(query, Object[].class).setParameter("groups", ids).getResultList()) {
            if (row[1] != null) {
                result.put((Long) row[0], (BigDecimal) row[1]);
            }
        }
        return result;
    }

    private Map<Long, BigDecimal> directCosts(List<Long> ids) {
        return groupSums("""
                SELECT e.projectGroupId, SUM(e.amount) FROM Expense e WHERE e.scopeType = 'PROJECT_GROUP'
                AND e.status = 'ACTIVE' AND e.projectGroupId IN :groups GROUP BY e.projectGroupId
                """, ids);
    }

    private Map<Long, BigDecimal> directRevenue(List<Long> ids) {
        return groupSums("""
                SELECT r.projectGroupId, SUM(r.amount) FROM Revenue r WHERE r.scopeType = 'PROJECT_GROUP'
                AND r.status = 'ACTIVE' AND r.projectGroupId IN :groups GROUP BY r.projectGroupId
                """, ids);
    }

    private Detail detail(ProjectGroup group) {
        long id = group.getProjectGroupId();
        Totals value = collect(id, groupProjects(id));
        Summary summary = summary(group, value.projects().size(), value.cost(), value.revenue());
        String roi = value.cost().signum() == 0 ? null : value.revenue().subtract(value.cost())
                .movePointRight(2).divide(value.cost(), 6, RoundingMode.HALF_UP).toPlainString();
        return new Detail(id, summary.name(), summary.description(), summary.startDate(), summary.endDate(),
                summary.status(), summary.createdAt(), summary.projectCount(), summary.actualCost(),
                summary.actualRevenue(), summary.profit(), value.projects(), entries("""
                SELECT e.expenseId, e.expenseType, e.amount, e.occurredOn, e.memo, e.status, e.version
                FROM Expense e WHERE e.projectGroupId = :group AND e.scopeType = 'PROJECT_GROUP'
                ORDER BY e.occurredOn DESC, e.expenseId DESC
                """, id), entries("""
                SELECT r.revenueId, r.revenueType, r.amount, r.occurredOn, r.memo, r.status, r.version
                FROM Revenue r WHERE r.projectGroupId = :group AND r.scopeType = 'PROJECT_GROUP'
                ORDER BY r.occurredOn DESC, r.revenueId DESC
                """, id), roi);
    }

    private List<Entry> entries(String query, long groupId) {
        return entities.createQuery(query, Object[].class).setParameter("group", groupId).getResultList().stream()
                .map(row -> new Entry((Long) row[0], (String) row[1], money((BigDecimal) row[2]),
                        (LocalDate) row[3], (String) row[4], (String) row[5], (Long) row[6])).toList();
    }

    private static Summary summary(ProjectGroup group, long projects, BigDecimal cost, BigDecimal revenue) {
        return new Summary(group.getProjectGroupId(), group.getName(), group.getDescription(), group.getStartDate(),
                group.getEndDate(), group.getStatus(), group.getCreatedAt(), projects,
                money(cost), money(revenue), money(revenue.subtract(cost)));
    }

    private static BigDecimal sum(Map<Long, BigDecimal> amounts, long id) {
        return amounts.getOrDefault(id, BigDecimal.ZERO);
    }

    private static String money(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }

    private record Totals(BigDecimal cost, BigDecimal revenue, List<Project> projects) {
    }
}
