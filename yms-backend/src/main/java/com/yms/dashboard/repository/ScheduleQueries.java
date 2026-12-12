package com.yms.dashboard.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.yms.dashboard.dto.ScheduleCriteria;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;

/** 원본 Task의 날짜와 배정 정보를 제작팀·프로젝트 권한에 맞춰 조회한다. */
@Repository
public class ScheduleQueries {
    private final EntityManager entities;

    /** 일정의 조회용 영속성 컨텍스트를 연결한다. */
    public ScheduleQueries(EntityManager entities) {
        this.entities = entities;
    }

    /** 권한·기간과 모든 필터를 적용하고 지급 금액을 조회 단계에서 숨긴다. */
    public List<Row> find(long workspaceId, long userId, boolean workspaceManager, ScheduleCriteria criteria) {
        return entities.createQuery("""
                SELECT NEW com.yms.dashboard.repository.ScheduleQueries$Row(
                    task.projectTaskId, project.projectId, project.title, kind.taskTypeId, kind.name, worker.name,
                    task.startDate, task.endDate, task.status,
                    CASE WHEN :workspaceManager = TRUE
                               OR project.ownerMemberId = viewer.workspaceMemberId
                               OR participant.permissionLevel = 'EDIT'
                               OR assignment.userId = :userId
                         THEN task.workerAmount ELSE NULL END)
                FROM ProjectTask task
                JOIN task.project project
                JOIN task.taskType kind
                JOIN task.assigneeProjectMember assigned
                JOIN assigned.workspaceMember assignment
                JOIN assignment.user worker
                JOIN WorkspaceMember viewer ON viewer.workspaceId = project.workspaceId
                   AND viewer.userId = :userId
                   AND viewer.status = 'ACTIVE'
                LEFT JOIN ProjectMember participant ON participant.projectId = project.projectId
                   AND participant.workspaceMemberId = viewer.workspaceMemberId
                   AND participant.isActive = TRUE
                WHERE project.workspaceId = :workspaceId
                  AND project.deletedAt IS NULL
                  AND project.archivedAt IS NULL
                  AND task.deletedAt IS NULL
                  AND (:workspaceManager = TRUE OR project.ownerMemberId = viewer.workspaceMemberId
                       OR participant.projectMemberId IS NOT NULL)
                  AND ((:status IS NULL AND project.status <> 'CANCELLED') OR project.status = :status)
                  AND (:channelId IS NULL OR project.channelId = :channelId)
                  AND (:mineOnly = FALSE OR assignment.userId = :userId)
                  AND (:role IS NULL OR EXISTS (
                        SELECT 1 FROM UserRole professional
                        WHERE professional.userId = assignment.userId
                          AND professional.roleName = :role
                          AND professional.isActive = TRUE))
                  AND (:keyword IS NULL OR LOCATE(:keyword, LOWER(project.title)) > 0
                       OR LOCATE(:keyword, LOWER(kind.name)) > 0 OR LOCATE(:keyword, LOWER(task.content)) > 0
                       OR LOCATE(:keyword, LOWER(worker.name)) > 0)
                  AND COALESCE(task.startDate, task.endDate) <= :endDate
                  AND COALESCE(task.endDate, task.startDate) >= :startDate
                ORDER BY COALESCE(task.startDate, task.endDate)
                       , COALESCE(task.endDate, task.startDate)
                       , task.projectTaskId
                """, Row.class)
                .setParameter("workspaceId", workspaceId).setParameter("userId", userId)
                .setParameter("workspaceManager", workspaceManager).setParameter("status", criteria.status())
                .setParameter("channelId", criteria.channelId()).setParameter("mineOnly", criteria.mineOnly())
                .setParameter("role", criteria.role()).setParameter("keyword", criteria.keyword())
                .setParameter("startDate", criteria.startDate()).setParameter("endDate", criteria.endDate())
                .getResultList();
    }

    /** 마감 판정에 사용할 원본 종료일과 현재 표시용 작업 정보를 담는다. */
    public record Row(long taskId, long projectId, String projectTitle, long taskTypeId, String taskTypeName,
                      String workerName, LocalDate startDate, LocalDate endDate, String status,
                      BigDecimal workerAmount) {
    }
}
