package com.yms.settlement.repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.yms.project.entity.ProjectMember;
import com.yms.project.entity.VideoProject;
import com.yms.settlement.dto.SettlementFilter;
import com.yms.settlement.dto.SettlementFilter.DateRange;
import com.yms.settlement.entity.Settlement;
import com.yms.settlement.entity.SettlementItem;
import com.yms.task.entity.ProjectTask;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.TypedQuery;
import org.springframework.stereotype.Repository;

/** 제작팀 정산과 지급 후보 조회에서 같은 작업자·기간 범위를 적용한다. */
@Repository
public class SettlementQueries {
    private static final String HEADERS = """
            SELECT NEW com.yms.settlement.repository.SettlementQueries$HeaderRow(
                header, worker.status, workerAccount.name, creatorAccount.name, confirmerAccount.name, payerAccount.name)
            FROM Settlement header
            JOIN header.workerMember worker JOIN worker.user workerAccount
            JOIN header.createdByMember creator JOIN creator.user creatorAccount
            LEFT JOIN header.confirmedByMember confirmer LEFT JOIN confirmer.user confirmerAccount
            LEFT JOIN header.paidByMember payer LEFT JOIN payer.user payerAccount
            """;

    private static final String FILTER = """
            WHERE header.workspaceId = :workspaceId
              AND (:start IS NULL OR header.periodEnd >= :start)
              AND (:end IS NULL OR header.periodStart <= :end)
              AND (:worker IS NULL OR header.workerMemberId = :worker)
              AND (:status IS NULL OR header.status = :status)
            """;

    private static final String ELIGIBILITY = """
            FROM ProjectTask task JOIN task.project project JOIN task.taskType taskType
            JOIN task.assigneeProjectMember assignee JOIN assignee.workspaceMember worker JOIN worker.user account
            WHERE project.workspaceId = :workspaceId AND worker.workspaceId = :workspaceId
              AND (:workerId IS NULL OR worker.workspaceMemberId = :workerId)
              AND task.status = 'COMPLETED' AND task.deletedAt IS NULL AND task.workerAmount > 0
              AND task.completedAt >= :start AND task.completedAt < :end
              AND NOT EXISTS (
                  SELECT 1 FROM SettlementItem claimed WHERE claimed.projectTaskId = task.projectTaskId
                    AND (:included IS NULL OR claimed.settlementId <> :included))
            """;

    private final EntityManager entities;

    /** 정산 조회에 사용할 영속성 컨텍스트를 연결한다. */
    public SettlementQueries(EntityManager entities) {
        this.entities = entities;
    }

    /** 겹치는 기간을 포함해 정산 목록의 적용 페이지와 개수를 반환한다. */
    public HeaderPage page(long workspaceId, SettlementFilter filter) {
        long count = bind(entities.createQuery("SELECT COUNT(header) FROM Settlement header " + FILTER, Long.class),
                workspaceId, filter).getSingleResult();
        long lastPage = count == 0 ? 1 : (count - 1) / filter.size() + 1;
        long page = Math.min(filter.page(), lastPage);
        if (count == 0) {
            return new HeaderPage(List.of(), 0, 1, filter.size());
        }
        List<HeaderRow> rows = bind(entities.createQuery(HEADERS + FILTER
                + " ORDER BY header.periodEnd DESC, header.settlementId DESC", HeaderRow.class), workspaceId, filter)
                .setFirstResult(Math.toIntExact((page - 1) * filter.size())).setMaxResults(filter.size())
                .getResultList();
        return new HeaderPage(rows, count, page, filter.size());
    }

    /** 제작팀 범위에서 승인된 정산과 작업자·상태 변경자 이름을 조회한다. */
    public Optional<HeaderRow> header(long workspaceId, long settlementId, Long workerMemberId) {
        return entities.createQuery(HEADERS + """
                WHERE header.workspaceId = :workspaceId AND header.settlementId = :settlementId
                  AND (:worker IS NULL OR header.workerMemberId = :worker)
                """, HeaderRow.class).setParameter("workspaceId", workspaceId)
                .setParameter("settlementId", settlementId).setParameter("worker", workerMemberId)
                .getResultList().stream().findFirst();
    }

    /** 다수의 정산 표시 행에 필요한 지급 항목 개수를 함께 조회한다. */
    public Map<Long, Long> itemCounts(List<Long> ids) {
        Map<Long, Long> counts = new LinkedHashMap<>();
        if (!ids.isEmpty()) {
            entities.createQuery("""
                    SELECT NEW com.yms.settlement.repository.SettlementQueries$ItemCount(
                        item.settlementId, COUNT(item))
                    FROM SettlementItem item WHERE item.settlementId IN :ids GROUP BY item.settlementId
                    """, ItemCount.class).setParameter("ids", ids).getResultList()
                    .forEach(row -> counts.put(row.settlementId(), row.taskCount()));
        }
        return counts;
    }

    /** 원본 프로젝트·작업 종류의 상태와 저장된 지급액을 함께 조회한다. */
    public List<ItemRow> items(long settlementId) {
        return entities.createQuery("""
                SELECT NEW com.yms.settlement.repository.SettlementQueries$ItemRow(
                    item, project.projectId, project.title, project.deletedAt, taskType.name)
                FROM SettlementItem item JOIN item.projectTask task JOIN task.project project JOIN task.taskType taskType
                WHERE item.settlementId = :settlementId ORDER BY item.projectTaskId
                """, ItemRow.class).setParameter("settlementId", settlementId).getResultList();
    }

    /** 상태 및 서울 달력 날짜가 일치하는 현재의 지급 후보만 조회한다. */
    public List<PayableTask> candidates(long workspaceId, long workerMemberId, Long included, DateRange range) {
        return bindEligibility(entities.createQuery("""
                SELECT NEW com.yms.settlement.repository.SettlementQueries$PayableTask(
                    task.projectTaskId, project.projectId, assignee.projectMemberId, project.title, taskType.name,
                    task.completedAt, task.workerAmount)
                """ + ELIGIBILITY + " ORDER BY task.projectTaskId", PayableTask.class), workspaceId, workerMemberId,
                included, range).getResultList();
    }

    /** 기간 내 지급 후보를 작업자별로 집계하며 저장 최대 금액을 적용하지 않는다. */
    public List<WorkerTotal> workerTotals(long workspaceId, DateRange range) {
        return bindEligibility(entities.createQuery("""
                SELECT NEW com.yms.settlement.repository.SettlementQueries$WorkerTotal(
                    worker.workspaceMemberId, account.name, worker.status, COUNT(task), SUM(task.workerAmount))
                """ + ELIGIBILITY
                + " GROUP BY worker.workspaceMemberId, account.name, worker.status ORDER BY account.name,"
                + " worker.workspaceMemberId", WorkerTotal.class), workspaceId, null, null, range).getResultList();
    }

    /** 앞서 작업자 행을 잠근 뒤 프로젝트·참여자·작업 행 순으로 스냅샷을 잠근다. */
    public void lockSnapshotSources(List<PayableTask> candidates) {
        candidates.stream().map(PayableTask::projectId).distinct().sorted().forEach(id ->
                entities.find(VideoProject.class, id, LockModeType.PESSIMISTIC_WRITE));
        candidates.stream().map(PayableTask::assigneeId).distinct().sorted().forEach(id ->
                entities.find(ProjectMember.class, id, LockModeType.PESSIMISTIC_WRITE));
        candidates.stream().map(PayableTask::taskId).distinct().sorted().forEach(id ->
                entities.find(ProjectTask.class, id, LockModeType.PESSIMISTIC_WRITE));
    }

    /** 합계가 같은 재계산도 잠근 헤더의 버전을 한 단계 증가시킨다. */
    public void advanceVersion(Settlement settlement) {
        entities.createQuery("""
                UPDATE Settlement header SET header.version = header.version + 1
                WHERE header.settlementId = :settlementId
                """).setParameter("settlementId", settlement.getSettlementId()).executeUpdate();
        entities.refresh(settlement);
    }

    private static <T> TypedQuery<T> bind(TypedQuery<T> query, long workspaceId, SettlementFilter filter) {
        return query.setParameter("workspaceId", workspaceId).setParameter("start", filter.range().start())
                .setParameter("end", filter.range().end()).setParameter("worker", filter.workerMemberId())
                .setParameter("status", filter.status());
    }

    private static <T> TypedQuery<T> bindEligibility(TypedQuery<T> query, long workspaceId, Long workerId,
            Long included, DateRange range) {
        return query.setParameter("workspaceId", workspaceId).setParameter("workerId", workerId)
                .setParameter("included", included).setParameter("start", range.startsAt())
                .setParameter("end", range.endsBefore());
    }

    /** 작업자, 생성자, 확정자 및 지급 담당자의 이름을 함께 담는다. */
    public record HeaderRow(Settlement settlement, String memberStatus, String workerName, String createdByName,
                            String confirmedByName, String paidByName) {
    }

    /** 적용된 페이지, 개수와 정산 헤더 목록이다. */
    public record HeaderPage(List<HeaderRow> rows, long total, long page, int size) {
    }

    /** 목록용으로 집계한 정산별 작업 개수다. */
    public record ItemCount(long settlementId, long taskCount) {
    }

    /** 저장된 지급 항목과 해당 작업의 현재 표시값이다. */
    public record ItemRow(SettlementItem item, long projectId, String projectTitle, Instant projectDeletedAt,
                          String taskTypeName) {
    }

    /** 생성·재계산·확정에서 비교할 현재의 지급 대상 작업이다. */
    public record PayableTask(long taskId, long projectId, long assigneeId, String projectTitle, String taskTypeName,
                              Instant completedAt, BigDecimal amount) {
    }

    /** 현재 지급 대상 작업의 작업자별 기간 합계이다. */
    public record WorkerTotal(long workerId, String name, String status, long taskCount, BigDecimal amount) {
    }
}
