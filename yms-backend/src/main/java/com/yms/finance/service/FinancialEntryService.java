package com.yms.finance.service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.response.PageResponse;
import com.yms._core.security.ResourceAccessGuard;
import com.yms.finance.dto.FinancialEntryRequest.Filter;
import com.yms.finance.dto.FinancialEntryResponse.Entry;
import com.yms.finance.dto.FinancialEntryResponse.Page;
import com.yms.finance.entity.Expense;
import com.yms.finance.entity.FinancialEntry;
import com.yms.finance.entity.FinancialEntryValues;
import com.yms.finance.entity.Revenue;
import com.yms.project.entity.VideoProject;
import com.yms.workspace.service.WorkspaceMemberAccess;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Query;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 비용과 수익의 귀속, 관리자 권한, 버전 및 무효화를 동일하게 처리한다. */
@Service
public class FinancialEntryService {
    private static final String WHERE = """
            WHERE e.workspaceId = :workspaceId
              AND (:startDate IS NULL OR e.occurredOn >= :startDate)
              AND (:endDate IS NULL OR e.occurredOn <= :endDate)
              AND (:scope IS NULL OR e.scopeType = :scope)
              AND (:channel IS NULL OR e.channelId = :channel)
              AND (:groupId IS NULL OR e.projectGroupId = :groupId)
              AND (:project IS NULL OR e.projectId = :project)
              AND (:status IS NULL OR e.status = :status)
            """;
    private static final String TARGET_JOINS = " LEFT JOIN e.channel c LEFT JOIN e.projectGroup g LEFT JOIN e.project p ";

    private final EntityManager entities;
    private final ResourceAccessGuard access;
    private final WorkspaceMemberAccess members;
    private final Clock clock;

    /** 현재 제작팀 역할, 영속성 트랜잭션과 감사 시각을 사용한다. */
    public FinancialEntryService(EntityManager entities, ResourceAccessGuard access, WorkspaceMemberAccess members,
            Clock clock) {
        this.entities = entities;
        this.access = access;
        this.members = members;
        this.clock = clock;
    }

    /** 관리자에게 조건에 해당하는 직접 귀속 항목의 페이지를 반환한다. */
    @Transactional(readOnly = true)
    public Page<Entry> list(long userId, long workspaceId, Kind kind, Filter filter) {
        String role = access.requireWorkspaceMembership(userId, workspaceId);
        if (!"OWNER".equals(role) && !"ADMIN".equals(role)) {
            throw new ApiException(ApiErrorCode.FORBIDDEN_FINANCE_ACCESS);
        }
        String from = " FROM " + kind.entity.getSimpleName() + " e ";
        String where = WHERE + " AND (:type IS NULL OR e." + kind.typeField + " = :type)";
        long count = bind(entities.createQuery("SELECT COUNT(e)" + from + where, Long.class),
                workspaceId, filter).getSingleResult();
        PageResponse.Window window = PageResponse.window(filter.page(), filter.size(), count,
                PageResponse.Numbering.ONE_BASED);
        List<Entry> items = List.of();
        if (count > 0) {
            String query = select(from) + where + " ORDER BY e.occurredOn DESC, e." + kind.idField + " DESC";
            items = bind(entities.createQuery(query, Object[].class), workspaceId, filter)
                    .setFirstResult(Math.toIntExact(window.offset())).setMaxResults(window.pageSize())
                    .getResultList().stream().map(FinancialEntryService::item).toList();
        }
        return new Page<>(items, count, window.page(), window.pageSize());
    }

    /** 유효한 귀속과 관리자 행위자를 검증하여 새 장부 항목을 기록한다. */
    @Transactional
    public Entry create(long userId, long workspaceId, Kind kind, FinancialEntryValues value) {
        long actor = lockWriter(userId, workspaceId);
        validateTargets(workspaceId, null, value);
        FinancialEntry entry = kind == Kind.EXPENSE
                ? new Expense(workspaceId, actor, value, now()) : new Revenue(workspaceId, actor, value, now());
        entities.persist(entry);
        entities.flush();
        return readItem(workspaceId, kind, entry.id());
    }

    /** 요청 버전의 유효한 항목에 귀속과 발생 정보를 한 번에 변경한다. */
    @Transactional
    public Entry edit(long userId, long workspaceId, Kind kind, long id, long version, FinancialEntryValues value) {
        long actor = lockWriter(userId, workspaceId);
        FinancialEntry entry = forWrite(workspaceId, kind, id, version);
        validateTargets(workspaceId, entry.getProjectId(), value);
        entry.edit(value, actor, now());
        entities.flush();
        return readItem(workspaceId, kind, id);
    }

    /** 현재 금액과 귀속 이력을 보존하고 유효한 항목만 무효화한다. */
    @Transactional
    public Entry markVoided(long userId, long workspaceId, Kind kind, long id, long version) {
        long actor = lockWriter(userId, workspaceId);
        FinancialEntry entry = forWrite(workspaceId, kind, id, version);
        entry.markVoided(actor, now());
        entities.flush();
        return readItem(workspaceId, kind, id);
    }

    private FinancialEntry forWrite(long workspaceId, Kind kind, long id, long version) {
        FinancialEntry entry = entities.createQuery("SELECT e FROM " + kind.entity.getSimpleName()
                        + " e WHERE e.workspaceId = :workspaceId AND e." + kind.idField + " = :id", kind.entity)
                .setParameter("workspaceId", workspaceId).setParameter("id", id)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE).getResultList().stream().findFirst()
                .orElseThrow(() -> new ApiException(ApiErrorCode.FINANCIAL_ENTRY_NOT_FOUND));
        if (entry.getVersion() != version) {
            throw new ApiException(kind.conflict);
        }
        if (!"ACTIVE".equals(entry.getStatus())) {
            throw new ApiException(ApiErrorCode.INVALID_RESOURCE_STATE);
        }
        return entry;
    }

    private long lockWriter(long userId, long workspaceId) {
        long actor = members.requireFinanceManagerForWrite(userId, workspaceId);
        // 그룹 변경과 같이 제작팀 FK 행을 하위 귀속 행보다 먼저 잠근다.
        boolean exists = !entities.createQuery("""
                SELECT w.workspaceId FROM Workspace w WHERE w.workspaceId = :workspaceId AND w.isDeleted = false
                """, Long.class).setParameter("workspaceId", workspaceId).setLockMode(LockModeType.PESSIMISTIC_READ)
                .getResultList().isEmpty();
        if (!exists) {
            throw new ApiException(ApiErrorCode.FORBIDDEN_WORKSPACE_ACCESS);
        }
        return actor;
    }

    private void validateTargets(long workspaceId, Long originalProjectId, FinancialEntryValues value) {
        // 프로젝트 연결 변경과 같은 순서로 그룹·채널을 먼저 잠그고, 프로젝트는 ID 순으로 처리한다.
        boolean targetExists = switch (value.scopeType()) {
            case "CHANNEL" -> lockTarget("""
                    SELECT c.channelId FROM Channel c WHERE c.workspaceId = :workspaceId AND c.channelId = :id
                    """, workspaceId, value.channelId());
            case "PROJECT_GROUP" -> lockTarget("""
                    SELECT g.projectGroupId FROM ProjectGroup g
                     WHERE g.workspaceId = :workspaceId AND g.projectGroupId = :id
                    """, workspaceId, value.projectGroupId());
            default -> true;
        };
        Long targetProjectId = value.projectId();
        Map<Long, VideoProject> projects = new HashMap<>();
        Stream.of(originalProjectId, targetProjectId).filter(Objects::nonNull).distinct().sorted()
                .forEach(id -> projects.put(id, lockProject(workspaceId, id)));
        VideoProject original = projects.get(originalProjectId);
        if (original != null && original.getDeletedAt() != null) {
            throw new ApiException(ApiErrorCode.INVALID_RESOURCE_STATE);
        }
        VideoProject target = projects.get(targetProjectId);
        if (!targetExists || (originalProjectId != null && original == null)
                || (targetProjectId != null && (target == null || target.getDeletedAt() != null))) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
    }

    private boolean lockTarget(String jpql, long workspaceId, long id) {
        return !entities.createQuery(jpql, Long.class).setParameter("workspaceId", workspaceId).setParameter("id", id)
                .setLockMode(LockModeType.PESSIMISTIC_READ).getResultList().isEmpty();
    }

    private VideoProject lockProject(long workspaceId, long id) {
        return entities.createQuery("""
                SELECT p FROM VideoProject p WHERE p.workspaceId = :workspaceId AND p.projectId = :id
                """, VideoProject.class).setParameter("workspaceId", workspaceId).setParameter("id", id)
                .setLockMode(LockModeType.PESSIMISTIC_READ).getResultList().stream().findFirst()
                .orElse(null);
    }

    private Entry readItem(long workspaceId, Kind kind, long id) {
        return item(entities.createQuery(select(" FROM " + kind.entity.getSimpleName() + " e ")
                        + " WHERE e.workspaceId = :workspaceId AND e." + kind.idField + " = :id", Object[].class)
                .setParameter("workspaceId", workspaceId).setParameter("id", id).getSingleResult());
    }

    private static String select(String from) {
        return "SELECT e, CASE e.scopeType WHEN 'CHANNEL' THEN c.name WHEN 'PROJECT_GROUP' THEN g.name"
                + " WHEN 'PROJECT' THEN p.title ELSE '제작팀' END, p.deletedAt" + from + TARGET_JOINS;
    }

    private static Entry item(Object[] row) {
        FinancialEntry entry = (FinancialEntry) row[0];
        String target = (String) row[1];
        boolean deleted = row[2] != null;
        return new Entry(entry.id(), entry.values(), deleted ? "삭제된 프로젝트 · " + target : target,
                deleted, entry.getStatus(), entry.getVersion());
    }

    private static <T extends Query> T bind(T query, long workspaceId, Filter filter) {
        query.setParameter("workspaceId", workspaceId).setParameter("startDate", filter.startDate())
                .setParameter("endDate", filter.endDate()).setParameter("scope", filter.scope())
                .setParameter("channel", filter.channelId()).setParameter("groupId", filter.projectGroupId())
                .setParameter("project", filter.projectId()).setParameter("status", filter.status())
                .setParameter("type", filter.type());
        return query;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }

    /** 비용과 수익의 고정된 엔티티, API 필드 및 유형 코드를 유지한다. */
    public enum Kind {
        EXPENSE(Expense.class, "expenseId", "expenseType", ApiErrorCode.EXPENSE_VERSION_CONFLICT,
                Set.of("STUDIO", "EQUIPMENT", "CAST", "OUTSOURCING", "LICENSE", "MATERIALS", "ADVERTISING",
                        "TRANSPORT", "OTHER")),
        REVENUE(Revenue.class, "revenueId", "revenueType", ApiErrorCode.REVENUE_VERSION_CONFLICT,
                Set.of("YOUTUBE_PLATFORM", "SPONSORSHIP", "AFFILIATE", "MERCHANDISE", "MEMBERSHIP", "OTHER"));

        private final Class<? extends FinancialEntry> entity;
        private final String idField;
        private final String typeField;
        private final ApiErrorCode conflict;
        private final Set<String> types;

        Kind(Class<? extends FinancialEntry> entity, String idField, String typeField, ApiErrorCode conflict,
                Set<String> types) {
            this.entity = entity;
            this.idField = idField;
            this.typeField = typeField;
            this.conflict = conflict;
            this.types = types;
        }

        /** 사용자가 전달하는 등록·수정 본문의 장부 유형 필드 키를 반환한다. */
        public String typeField() {
            return typeField;
        }

        /** 조회와 저장에 허용되는 유형 코드를 반환한다. */
        public Set<String> types() {
            return types;
        }
    }
}
