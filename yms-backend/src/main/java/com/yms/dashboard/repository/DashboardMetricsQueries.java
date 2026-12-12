package com.yms.dashboard.repository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;

import com.yms.dashboard.dto.DashboardMetricsOperations.ProjectProgress;
import com.yms.dashboard.dto.DashboardMetricsOperations.WorkerLoad;
import com.yms.dashboard.dto.DashboardMetricsSummary;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;

/** Dashboard 카드와 운영 지표를 보관·논리 삭제 범위를 적용해 집계합니다. */
@Repository
public class DashboardMetricsQueries {
    private static final String ACTIVE_PROJECTS = """
            p.workspaceId = :workspaceId AND p.deletedAt IS NULL AND p.archivedAt IS NULL
            """;
    private static final String VISIBLE_PROJECTS = """
            AND (:manager = true OR EXISTS (
                SELECT pm.projectMemberId FROM ProjectMember pm
                WHERE pm.projectId = p.projectId AND pm.workspaceMemberId = :actorId AND pm.isActive = true
            ))
            """;

    private final EntityManager entities;

    /** 호출 서비스의 같은 조회 스냅샷에서 여러 지표를 집계합니다. */
    public DashboardMetricsQueries(EntityManager entities) {
        this.entities = entities;
    }

    /** 볼 수 있는 프로젝트와 작업에 대해서만 네 가지 요약 카드 값을 계산합니다. */
    public DashboardMetricsSummary summary(long workspaceId, long actorId, boolean manager, LocalDate today) {
        long projectCount = entities.createQuery("""
                SELECT COUNT(p.projectId) FROM VideoProject p WHERE
                """ + ACTIVE_PROJECTS + VISIBLE_PROJECTS + """
                AND p.status IN ('PLANNING', 'EDITING', 'REVIEW')
                """, Long.class).setParameter("workspaceId", workspaceId).setParameter("actorId", actorId)
                .setParameter("manager", manager).getSingleResult();
        Object[] taskCounts = entities.createQuery("""
                SELECT COALESCE(SUM(CASE WHEN assignee.workspaceMemberId = :actorId AND t.endDate IS NOT NULL
                                          AND t.status <> 'COMPLETED' THEN 1 ELSE 0 END), 0)
                     , COALESCE(SUM(CASE WHEN t.status = 'REVIEW' THEN 1 ELSE 0 END), 0)
                     , COALESCE(SUM(CASE WHEN t.status <> 'COMPLETED' AND t.endDate BETWEEN :today AND :dueSoon
                                          THEN 1 ELSE 0 END), 0)
                FROM ProjectTask t
                JOIN VideoProject p ON p.projectId = t.projectId
                LEFT JOIN ProjectMember assignee ON assignee.projectMemberId = t.assigneeProjectMemberId
                WHERE t.deletedAt IS NULL AND
                """ + ACTIVE_PROJECTS + VISIBLE_PROJECTS, Object[].class).setParameter("workspaceId", workspaceId)
                .setParameter("actorId", actorId).setParameter("manager", manager).setParameter("today", today)
                .setParameter("dueSoon", today.plusDays(3)).getSingleResult();
        return new DashboardMetricsSummary(projectCount, count(taskCounts[0]), count(taskCounts[1]),
                count(taskCounts[2]));
    }

    /** 현재 프로젝트의 전체·완료 작업 수를 세고 같은 시각이면 최신 프로젝트 ID를 먼저 보여 줍니다. */
    public List<ProjectProgress> projectProgress(long workspaceId) {
        return entities.createQuery("""
                SELECT p.projectId, p.title, p.status, COUNT(t.projectTaskId)
                     , SUM(CASE WHEN t.status = 'COMPLETED' THEN 1 ELSE 0 END)
                FROM VideoProject p
                LEFT JOIN ProjectTask t ON t.projectId = p.projectId AND t.deletedAt IS NULL
                WHERE
                """ + ACTIVE_PROJECTS + """
                GROUP BY p.projectId, p.title, p.status, p.updatedAt
                ORDER BY p.updatedAt DESC, p.projectId DESC
                """, Object[].class).setParameter("workspaceId", workspaceId).getResultList().stream()
                .map(DashboardMetricsQueries::progress).toList();
    }

    /** 배정 이후 담당 자격이 바뀐 경우에도 현재 저장된 담당자에게 미완료 작업을 합산합니다. */
    public List<WorkerLoad> workerLoad(long workspaceId) {
        return entities.createQuery("""
                SELECT m.workspaceMemberId, u.name, COUNT(t.projectTaskId)
                     , SUM(CASE WHEN t.status = 'PROGRESS' THEN 1 ELSE 0 END)
                FROM ProjectTask t
                JOIN VideoProject p ON p.projectId = t.projectId
                JOIN ProjectMember assignee ON assignee.projectMemberId = t.assigneeProjectMemberId
                JOIN WorkspaceMember m ON m.workspaceMemberId = assignee.workspaceMemberId
                JOIN User u ON u.userId = m.userId
                WHERE t.deletedAt IS NULL AND t.status <> 'COMPLETED' AND
                """ + ACTIVE_PROJECTS + """
                GROUP BY m.workspaceMemberId, u.name
                ORDER BY COUNT(t.projectTaskId) DESC, m.workspaceMemberId
                """, Object[].class).setParameter("workspaceId", workspaceId).getResultList().stream()
                .map(row -> new WorkerLoad((Long) row[0], (String) row[1], count(row[2]), count(row[3]))).toList();
    }

    private static long count(Object value) {
        return ((Number) value).longValue();
    }

    private static ProjectProgress progress(Object[] row) {
        long total = count(row[3]);
        long completed = count(row[4]);
        BigDecimal percent = total == 0 ? null : BigDecimal.valueOf(completed).multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(total), 2, RoundingMode.HALF_UP);
        return new ProjectProgress((Long) row[0], (String) row[1], (String) row[2], completed, total, percent);
    }
}
