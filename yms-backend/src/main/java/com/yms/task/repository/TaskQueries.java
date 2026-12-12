package com.yms.task.repository;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.yms.task.dto.TaskCriteria;
import com.yms.task.entity.ProjectTask;
import com.yms.task.entity.ProjectTaskHistory;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.springframework.stereotype.Repository;

/** 작업 페이지와 이력에 필요한 조회를 프로젝트 범위로 제한한다. */
@Repository
public class TaskQueries {
    private static final String RELATIONS = """
            FROM ProjectTask task
            JOIN task.taskType taskType
            JOIN task.assigneeProjectMember participant
            JOIN participant.workspaceMember assignee
            JOIN assignee.user account
            LEFT JOIN task.deletedByMember removedBy
            LEFT JOIN removedBy.user removedAccount
            """;
    private static final String SELECT_ROW = """
            SELECT NEW com.yms.task.repository.TaskQueries$TaskRow(task, taskType.name,
                assignee.workspaceMemberId, account.userId, account.name, participant.isActive,
                participant.permissionLevel, assignee.status, removedAccount.name)
            """;
    private static final String PROJECT_SCOPE = " WHERE task.projectId = :projectId";
    private static final String ID_FILTER = " AND task.projectTaskId = :taskId";

    private final EntityManager entities;

    /** 조회에 사용할 영속성 컨텍스트를 받는다. */
    public TaskQueries(EntityManager entities) {
        this.entities = entities;
    }

    /** 직접 이동과 조건 보정을 포함한 페이지를 같은 프로젝트 범위에서 조회한다. */
    public TaskWindow page(long projectId, long userId, TaskCriteria requested) {
        Filter filter = filter(projectId, userId, requested);
        Long anchorId = requested.anchorTaskId();
        if (anchorId == null) {
            return findPage(filter, requested.page(), requested.size(), false, false);
        }
        Optional<TaskRow> anchor = detail(projectId, anchorId)
                .filter(row -> (row.task().getDeletedAt() != null) == requested.deleted());
        if (anchor.isEmpty()) {
            return findPage(filter, requested.page(), requested.size(), false, false);
        }
        boolean matched = count(filter, ID_FILTER, Map.of("taskId", anchorId)) == 1;
        Filter selected = matched ? filter : filter(projectId, userId, requested.withoutFilters());
        ProjectTask task = anchor.orElseThrow().task();
        Instant stamp = requested.deleted() ? task.getDeletedAt() : task.getCreatedAt();
        String rank = " AND (" + selected.timestamp() + " > :stamp OR (" + selected.timestamp()
                + " = :stamp AND task.projectTaskId > :taskId))";
        long position = count(selected, rank, Map.of("stamp", stamp, "taskId", anchorId));
        TaskWindow window = findPage(selected, position / requested.size(), requested.size(), !matched, true);
        return window.rows().stream().anyMatch(row -> row.task().getProjectTaskId().equals(anchorId)) ? window
                : findPage(filter, requested.page(), requested.size(), false, false);
    }

    /** 해당 프로젝트에서의 작업 식별자와 표시용 관계값을 조회한다. */
    public Optional<TaskRow> detail(long projectId, long taskId) {
        return entities.createQuery(SELECT_ROW + RELATIONS + PROJECT_SCOPE + ID_FILTER, TaskRow.class)
                .setParameter("projectId", projectId).setParameter("taskId", taskId)
                .getResultList().stream().findFirst();
    }

    /** 확정 또는 지급 완료된 정산에 포함된 작업 ID만 반환한다. */
    public Set<Long> settled(Set<Long> ids) {
        if (ids.isEmpty()) {
            return Set.of();
        }
        return Set.copyOf(entities.createQuery("""
                SELECT item.projectTaskId FROM SettlementItem item JOIN item.settlement settlement
                WHERE item.projectTaskId IN :ids AND settlement.status IN ('CONFIRMED', 'PAID')
                """, Long.class).setParameter("ids", ids).getResultList());
    }

    /** 조회한 작업의 최신 반려 사유를 한 번에 조회한다. */
    public Map<Long, String> latestRejections(Set<Long> ids) {
        Map<Long, String> result = new LinkedHashMap<>();
        if (!ids.isEmpty()) {
            List<TaskRejection> rejections = entities.createQuery("""
                    SELECT NEW com.yms.task.repository.TaskQueries$TaskRejection(history.projectTaskId,
                        history.rejectionReason)
                    FROM ProjectTaskHistory history
                    WHERE history.projectTaskId IN :ids AND history.eventType = 'REJECTED'
                      AND NOT EXISTS (
                          SELECT 1 FROM ProjectTaskHistory newer
                          WHERE newer.projectTaskId = history.projectTaskId AND newer.eventType = 'REJECTED'
                            AND (newer.processedAt > history.processedAt OR (newer.processedAt = history.processedAt
                              AND newer.projectTaskHistoryId > history.projectTaskHistoryId)))
                    """, TaskRejection.class).setParameter("ids", ids).getResultList();
            rejections.forEach(row -> result.put(row.taskId(), row.reason()));
        }
        return result;
    }

    /** 작업 이력과 처리자의 이름을 최신순으로 조회한다. */
    public List<HistoryRow> histories(long taskId) {
        return entities.createQuery("""
                SELECT NEW com.yms.task.repository.TaskQueries$HistoryRow(history, account.name)
                FROM ProjectTaskHistory history JOIN history.processedByMember actor JOIN actor.user account
                WHERE history.projectTaskId = :taskId
                ORDER BY history.processedAt DESC, history.projectTaskHistoryId DESC
                """, HistoryRow.class).setParameter("taskId", taskId).getResultList();
    }

    /** 과거 변경 이력의 작업 종류 ID에 대응하는 현재 표시 이름을 조회한다. */
    public Map<Long, String> typeNames(Set<Long> ids) {
        return names("""
                SELECT NEW com.yms.task.repository.TaskQueries$ReferenceName(taskType.taskTypeId, taskType.name)
                FROM TaskType taskType WHERE taskType.taskTypeId IN :ids
                """, ids);
    }

    /** 과거 변경 이력의 담당자 ID에 대응하는 현재 표시 이름을 조회한다. */
    public Map<Long, String> assigneeNames(Set<Long> ids) {
        return names("""
                SELECT NEW com.yms.task.repository.TaskQueries$ReferenceName(participant.projectMemberId, account.name)
                FROM ProjectMember participant JOIN participant.workspaceMember membership JOIN membership.user account
                WHERE participant.projectMemberId IN :ids
                """, ids);
    }

    private Map<Long, String> names(String jpql, Set<Long> ids) {
        Map<Long, String> result = new LinkedHashMap<>();
        if (!ids.isEmpty()) {
            entities.createQuery(jpql, ReferenceName.class).setParameter("ids", ids).getResultList()
                    .forEach(row -> result.put(row.id(), row.name()));
        }
        return result;
    }

    private TaskWindow findPage(Filter filter, long requestedPage, int size, boolean overridden, boolean anchor) {
        long total = count(filter, "", Map.of());
        long totalPages = total == 0 ? 1 : (total - 1) / size + 1;
        long page = Math.min(requestedPage, totalPages - 1);
        if (total == 0) {
            return new TaskWindow(List.of(), 0, size, 0, 1, overridden, anchor);
        }
        TypedQuery<TaskRow> query = entities.createQuery(SELECT_ROW + RELATIONS + filter.where()
                + " ORDER BY " + filter.timestamp() + " DESC, task.projectTaskId DESC", TaskRow.class);
        filter.values().forEach(query::setParameter);
        List<TaskRow> rows = query.setFirstResult(Math.toIntExact(page * size)).setMaxResults(size).getResultList();
        return new TaskWindow(rows, page, size, total, totalPages, overridden, anchor);
    }

    private long count(Filter filter, String additional, Map<String, Object> additionalValues) {
        TypedQuery<Long> query = entities.createQuery("SELECT COUNT(task) " + RELATIONS + filter.where() + additional,
                Long.class);
        filter.values().forEach(query::setParameter);
        additionalValues.forEach(query::setParameter);
        return query.getSingleResult();
    }

    private static Filter filter(long projectId, long userId, TaskCriteria criteria) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("projectId", projectId);
        StringBuilder where = new StringBuilder(PROJECT_SCOPE)
                .append(criteria.deleted() ? " AND task.deletedAt IS NOT NULL" : " AND task.deletedAt IS NULL");
        if (criteria.keyword() != null) {
            where.append("""
                     AND (LOCATE(LOWER(:keyword), LOWER(task.content)) > 0
                       OR LOCATE(LOWER(:keyword), LOWER(taskType.name)) > 0
                       OR LOCATE(LOWER(:keyword), LOWER(account.name)) > 0)
                    """);
            parameters.put("keyword", criteria.keyword());
        }
        if (criteria.taskTypeId() != null) {
            where.append(" AND task.taskTypeId = :taskTypeId");
            parameters.put("taskTypeId", criteria.taskTypeId());
        }
        if (criteria.assigneeProjectMemberId() != null) {
            where.append(" AND task.assigneeProjectMemberId = :assigneeId");
            parameters.put("assigneeId", criteria.assigneeProjectMemberId());
        }
        if (!"ALL".equals(criteria.status())) {
            where.append(" AND task.status = :status");
            parameters.put("status", criteria.status());
        }
        if (criteria.mineOnly()) {
            where.append(" AND account.userId = :userId");
            parameters.put("userId", userId);
        }
        return new Filter(where.toString(), Map.copyOf(parameters),
                criteria.deleted() ? "task.deletedAt" : "task.createdAt");
    }

    /** 목록과 단건에서 공통으로 사용할 조회 결과다. */
    public record TaskRow(ProjectTask task, String taskTypeName, Long assigneeWorkspaceMemberId, Long assigneeUserId,
                          String assigneeName, boolean participantActive, String participantPermission,
                          String membershipStatus, String deletedByName) {
    }

    /** 페이지와 직접 이동 여부를 포함한 데이터베이스 조회 결과다. */
    public record TaskWindow(List<TaskRow> rows, long page, int size, long total, long totalPages,
                             boolean overridden, boolean anchor) {
    }

    /** 작업별 최신 반려 사유를 전달하는 조회 결과다. */
    public record TaskRejection(long taskId, String reason) {
    }

    /** 처리자 이름과 저장된 변경 이력을 함께 전달한다. */
    public record HistoryRow(ProjectTaskHistory history, String actorName) {
    }

    /** 이름으로 바꿔 표시할 이력 참조를 나타낸다. */
    public record ReferenceName(Long id, String name) {
    }

    private record Filter(String where, Map<String, Object> values, String timestamp) {
    }
}
