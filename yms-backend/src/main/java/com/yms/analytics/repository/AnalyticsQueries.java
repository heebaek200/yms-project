package com.yms.analytics.repository;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.analytics.dto.AnalyticsFilter;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.springframework.stereotype.Repository;

/** 분석 대상과 완료 작업·활성 장부의 금액을 제작팀 범위에서 조회합니다. */
@Repository
public class AnalyticsQueries {
    private final EntityManager entities;

    /** 필터 및 금액 집계에 사용할 영속성 컨텍스트를 받습니다. */
    public AnalyticsQueries(EntityManager entities) {
        this.entities = entities;
    }

    /** 모든 선택 ID가 현재 제작팀의 대상인지 개별적으로 확인합니다. */
    public void validateTargets(long workspaceId, AnalyticsFilter filter) {
        requireTarget(workspaceId, filter.channelId(), """
                SELECT c.channelId FROM Channel c WHERE c.workspaceId = :workspace AND c.channelId = :id
                """, ApiErrorCode.CHANNEL_NOT_FOUND);
        requireTarget(workspaceId, filter.projectGroupId(), """
                SELECT g.projectGroupId FROM ProjectGroup g WHERE g.workspaceId = :workspace AND g.projectGroupId = :id
                """, ApiErrorCode.PROJECT_GROUP_NOT_FOUND);
        requireTarget(workspaceId, filter.projectId(), """
                SELECT p.projectId FROM VideoProject p WHERE p.workspaceId = :workspace AND p.projectId = :id
                """, ApiErrorCode.PROJECT_NOT_FOUND);
    }

    /** 필터에 맞는 프로젝트를 보관·삭제 여부와 관계없이 ID 순으로 가져옵니다. */
    public List<Project> projects(long workspaceId, AnalyticsFilter filter) {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("workspace", workspaceId);
        StringBuilder statement = new StringBuilder("""
                SELECT p.projectId, p.title, p.channelId, c.name, p.projectGroupId, p.status
                     , CASE WHEN p.archivedAt IS NULL THEN FALSE ELSE TRUE END
                     , CASE WHEN p.deletedAt IS NULL THEN FALSE ELSE TRUE END
                FROM VideoProject p JOIN p.channel c WHERE p.workspaceId = :workspace
                """);
        equal(statement, parameters, "p.channelId", "channel", filter.channelId());
        equal(statement, parameters, "p.projectGroupId", "projectGroup", filter.projectGroupId());
        equal(statement, parameters, "p.projectId", "project", filter.projectId());
        equal(statement, parameters, "p.status", "status", filter.projectStatus());
        if ("PROJECT_GROUP".equals(filter.scopeType())) {
            statement.append(" AND p.projectGroupId IS NOT NULL");
        }
        statement.append(" ORDER BY p.projectId");
        return query(statement.toString(), parameters).getResultList().stream()
                .map(row -> new Project((Long) row[0], (String) row[1], (Long) row[2], (String) row[3],
                        (Long) row[4], (String) row[5], (Boolean) row[6], (Boolean) row[7])).toList();
    }

    /** 선택된 그룹 또는 프로젝트 조건에 맞는 그룹을 이름과 상태와 함께 조회합니다. */
    public List<Group> groups(long workspaceId, AnalyticsFilter filter, Collection<Long> selected) {
        if (filter.projectGroupId() == null && filter.hasProjectSelector() && selected.isEmpty()) {
            return List.of();
        }
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("workspace", workspaceId);
        StringBuilder statement = new StringBuilder("""
                SELECT g.projectGroupId, g.name, g.status FROM ProjectGroup g WHERE g.workspaceId = :workspace
                """);
        if (filter.projectGroupId() != null) {
            equal(statement, parameters, "g.projectGroupId", "projectGroup", filter.projectGroupId());
        } else if (filter.hasProjectSelector()) {
            statement.append(" AND g.projectGroupId IN :selected");
            parameters.put("selected", selected);
        }
        return query(statement + " ORDER BY g.projectGroupId", parameters).getResultList().stream()
                .map(row -> new Group((Long) row[0], (String) row[1], (String) row[2])).toList();
    }

    /** 비삭제 완료 작업을 서울 날짜 범위로 제한하고 프로젝트별 작업비를 합산합니다. */
    public Map<Long, BigDecimal> workers(AnalyticsFilter filter, Collection<Long> projectIds) {
        if (projectIds.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("ids", projectIds);
        StringBuilder statement = new StringBuilder("""
                SELECT t.projectId, SUM(t.workerAmount) FROM ProjectTask t
                WHERE t.projectId IN :ids AND t.deletedAt IS NULL AND t.status = 'COMPLETED'
                """);
        bound(statement, parameters, "t.completedAt", ">=", "start", filter.completedFrom());
        bound(statement, parameters, "t.completedAt", "<", "end", filter.completedBefore());
        return amounts(query(statement + " GROUP BY t.projectId", parameters).getResultList());
    }

    /** 선택 기간의 ACTIVE 직접 비용을 지정 귀속으로만 합산합니다. */
    public Map<Long, BigDecimal> expenses(long workspaceId, AnalyticsFilter filter, Scope scope, Collection<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        String target = "e." + scope.field;
        return amounts(ledger(workspaceId, filter, scope, ids,
                "SELECT " + target + ", SUM(e.amount) FROM Expense e", target, target));
    }

    /** 선택 기간의 ACTIVE 직접 수익을 지정 귀속과 수익 종류로 합산합니다. */
    public List<Revenue> revenues(long workspaceId, AnalyticsFilter filter, Scope scope, Collection<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        String target = "e." + scope.field;
        return ledger(workspaceId, filter, scope, ids,
                "SELECT " + target + ", e.revenueType, SUM(e.amount) FROM Revenue e", target, target + ", e.revenueType")
                .stream().map(row -> new Revenue((Long) row[0], (String) row[1], (BigDecimal) row[2])).toList();
    }

    private List<Object[]> ledger(long workspaceId, AnalyticsFilter filter, Scope scope, Collection<Long> ids,
            String select, String target, String grouping) {
        Map<String, Object> parameters = new HashMap<>(Map.of("workspace", workspaceId, "scope", scope.name(), "ids", ids));
        StringBuilder statement = new StringBuilder(select).append(" WHERE e.workspaceId = :workspace AND e.status = 'ACTIVE'")
                .append(" AND e.scopeType = :scope AND ").append(target).append(" IN :ids");
        bound(statement, parameters, "e.occurredOn", ">=", "start", filter.startDate());
        bound(statement, parameters, "e.occurredOn", "<=", "end", filter.endDate());
        return query(statement + " GROUP BY " + grouping, parameters).getResultList();
    }

    private void requireTarget(long workspaceId, Long id, String statement, ApiErrorCode error) {
        if (id != null && entities.createQuery(statement, Long.class).setParameter("workspace", workspaceId)
                .setParameter("id", id).getResultList().isEmpty()) {
            throw new ApiException(error);
        }
    }

    private TypedQuery<Object[]> query(String statement, Map<String, Object> parameters) {
        TypedQuery<Object[]> query = entities.createQuery(statement, Object[].class);
        parameters.forEach(query::setParameter);
        return query;
    }

    private static void equal(StringBuilder statement, Map<String, Object> parameters, String field, String parameter, Object value) {
        bound(statement, parameters, field, "=", parameter, value);
    }

    private static void bound(StringBuilder statement, Map<String, Object> parameters, String field, String comparison,
            String parameter, Object value) {
        if (value != null) {
            statement.append(" AND ").append(field).append(' ').append(comparison).append(" :").append(parameter);
            parameters.put(parameter, value);
        }
    }

    private static Map<Long, BigDecimal> amounts(List<Object[]> rows) {
        Map<Long, BigDecimal> result = new HashMap<>();
        rows.forEach(row -> result.put((Long) row[0], (BigDecimal) row[1]));
        return result;
    }

    /** 허용된 직접 비용·수익 귀속과 JPQL에서 사용할 식별자 필드입니다. */
    public enum Scope {
        PROJECT("projectId"),
        PROJECT_GROUP("projectGroupId");

        private final String field;

        Scope(String field) {
            this.field = field;
        }
    }

    /** 소속, 상태와 삭제·보관 기준을 보존한 프로젝트 재무 출처입니다. */
    public record Project(long id, String title, long channelId, String channelName, Long groupId, String status,
            boolean archived, boolean deleted) {
    }

    /** 선택된 비교 그룹의 기본 정보입니다. */
    public record Group(long id, String name, String status) {
    }

    /** 한 프로젝트 또는 그룹의 수익 종류별 장부 합계입니다. */
    public record Revenue(long targetId, String type, BigDecimal amount) {
    }
}
