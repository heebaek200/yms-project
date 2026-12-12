package com.yms.settlement.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.error.PersistenceConstraints;
import com.yms.notification.service.NotificationService;
import com.yms.settlement.dto.SettlementDtos.AdminDetail;
import com.yms.settlement.dto.SettlementDtos.AmountChange;
import com.yms.settlement.dto.SettlementDtos.Deletion;
import com.yms.settlement.dto.SettlementDtos.Item;
import com.yms.settlement.dto.SettlementDtos.Recalculation;
import com.yms.settlement.dto.SettlementFilter.DateRange;
import com.yms.settlement.entity.Settlement;
import com.yms.settlement.entity.SettlementItem;
import com.yms.settlement.repository.SettlementItemRepository;
import com.yms.settlement.repository.SettlementQueries;
import com.yms.settlement.repository.SettlementQueries.ItemRow;
import com.yms.settlement.repository.SettlementQueries.PayableTask;
import com.yms.settlement.repository.SettlementRepository;
import com.yms.settlement.service.SettlementAccess.Locked;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 작업자 후보와 점유·상태 변경을 하나의 정산 트랜잭션에서 처리한다. */
@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
public class SettlementWriteService {
    private static final String DRAFT = "DRAFT";
    private static final String CONFIRMED = "CONFIRMED";
    private static final BigDecimal MAXIMUM_TOTAL = new BigDecimal("9999999999999.99");
    private static final BigDecimal ZERO = new BigDecimal("0.00");

    private final SettlementAccess access;
    private final SettlementRepository settlements;
    private final SettlementItemRepository items;
    private final SettlementQueries queries;
    private final SettlementReadService reads;
    private final NotificationService notifications;
    private final Clock clock;

    /** 정산 쓰기, 작업 잠금, 응답 변환과 알림을 연결한다. */
    public SettlementWriteService(SettlementAccess access, SettlementRepository settlements,
            SettlementItemRepository items, SettlementQueries queries, SettlementReadService reads,
            NotificationService notifications, Clock clock) {
        this.access = access;
        this.settlements = settlements;
        this.items = items;
        this.queries = queries;
        this.reads = reads;
        this.notifications = notifications;
        this.clock = clock;
    }

    /** 대상 후보를 확보한 뒤 합계를 검증하고 헤더와 작업 점유를 함께 만든다. */
    public AdminDetail create(long workspaceId, long userId, long workerMemberId, DateRange period) {
        Locked scope = access.lock(workspaceId, userId, workerMemberId);
        List<PayableTask> candidates = queries.candidates(workspaceId, workerMemberId, null, period);
        requireCandidates(candidates);
        BigDecimal total = total(candidates);
        Settlement settlement = settlements.save(Settlement.draft(workspaceId, workerMemberId, period.start(),
                period.end(), total, scope.actor().getWorkspaceMemberId(), now()));
        for (PayableTask candidate : candidates) {
            reserve(settlement.getSettlementId(), candidate);
        }
        return reads.current(workspaceId, settlement.getSettlementId());
    }

    /** 초안의 점유를 다시 계산하며 기존 작업과 금액에서 달라진 값을 반환한다. */
    public Recalculation recalculate(long workspaceId, long userId, long settlementId, long expectedVersion) {
        Mutation mutation = lock(workspaceId, userId, settlementId, DRAFT, expectedVersion);
        Settlement settlement = mutation.settlement();
        List<PayableTask> candidates = currentCandidates(settlement);
        BigDecimal total = total(candidates);
        String previousTotal = SettlementReadService.money(settlement.getTotalAmount());
        Map<Long, ItemRow> previous = byTask(queries.items(settlementId));
        List<Item> removed = new ArrayList<>();
        List<AmountChange> amounts = new ArrayList<>();
        Set<Long> added = new HashSet<>();
        for (PayableTask candidate : candidates) {
            ItemRow prior = previous.remove(candidate.taskId());
            if (prior == null) {
                reserve(settlementId, candidate);
                added.add(candidate.taskId());
            } else {
                BigDecimal before = prior.item().getAmountSnapshot();
                prior.item().recalculate(candidate.amount(), candidate.completedAt());
                if (before.compareTo(candidate.amount()) != 0) {
                    amounts.add(new AmountChange(candidate.taskId(), SettlementReadService.money(before),
                            SettlementReadService.money(candidate.amount())));
                }
            }
        }
        for (ItemRow prior : previous.values()) {
            removed.add(SettlementReadService.displayItem(prior, true));
            items.delete(prior.item());
        }
        int beforeVersion = settlement.getVersion();
        settlement.recalculate(total);
        settlements.flush();
        if (settlement.getVersion() == beforeVersion) {
            queries.advanceVersion(settlement);
        }
        AdminDetail current = reads.current(workspaceId, settlementId);
        return new Recalculation(current, current.settlementItems().stream()
                .filter(item -> added.contains(item.taskId())).toList(), removed, amounts, previousTotal);
    }

    /** 초안을 삭제하며 해당 작업을 다른 초안에 포함할 수 있도록 점유를 해제한다. */
    public Deletion delete(long workspaceId, long userId, long settlementId, long expectedVersion) {
        Mutation mutation = lock(workspaceId, userId, settlementId, DRAFT, expectedVersion);
        List<SettlementItem> reserved = queries.items(settlementId).stream().map(ItemRow::item).toList();
        items.deleteAll(reserved);
        items.flush();
        settlements.delete(mutation.settlement());
        settlements.flush();
        return new Deletion(settlementId);
    }

    /** 최신 후보와 초안이 완전히 일치할 때만 표시용 스냅샷을 저장하고 확정한다. */
    public AdminDetail confirm(long workspaceId, long userId, long settlementId, long expectedVersion) {
        Mutation mutation = lock(workspaceId, userId, settlementId, DRAFT, expectedVersion);
        Settlement settlement = mutation.settlement();
        queries.lockSnapshotSources(currentCandidates(settlement));
        List<PayableTask> latest = currentCandidates(settlement);
        Map<Long, ItemRow> prior = byTask(queries.items(settlementId));
        if (latest.size() != prior.size() || latest.stream().anyMatch(candidate ->
                !samePayable(prior.get(candidate.taskId()), candidate))) {
            throw new ApiException(ApiErrorCode.SETTLEMENT_RECALCULATION_REQUIRED);
        }
        requireCandidates(latest);
        for (PayableTask candidate : latest) {
            prior.get(candidate.taskId()).item().confirm(candidate.projectTitle(), candidate.taskTypeName(),
                    candidate.amount(), candidate.completedAt());
        }
        settlement.confirm(mutation.access().actor().getWorkspaceMemberId(), now());
        settlements.flush();
        notify(mutation, "정산이 확정되었습니다.");
        return reads.current(workspaceId, settlementId);
    }

    /** 확정된 지급 내역의 상태와 처리자를 기록한다. */
    public AdminDetail markPaid(long workspaceId, long userId, long settlementId, long expectedVersion) {
        Mutation mutation = lock(workspaceId, userId, settlementId, CONFIRMED, expectedVersion);
        mutation.settlement().markPaid(mutation.access().actor().getWorkspaceMemberId(), now());
        settlements.flush();
        notify(mutation, "정산이 지급 완료 상태로 변경되었습니다.");
        return reads.current(workspaceId, settlementId);
    }

    private Mutation lock(long workspaceId, long userId, long settlementId, String status, long expectedVersion) {
        access.admin(workspaceId, userId);
        long workerMemberId = settlements.workerFor(workspaceId, settlementId)
                .orElseThrow(SettlementWriteService::notFound);
        Locked actors = access.lock(workspaceId, userId, workerMemberId);
        Settlement header = settlements.findForWrite(workspaceId, settlementId)
                .orElseThrow(SettlementWriteService::notFound);
        if (!status.equals(header.getStatus())) {
            throw new ApiException(DRAFT.equals(status) ? ApiErrorCode.SETTLEMENT_NOT_DRAFT
                    : ApiErrorCode.SETTLEMENT_NOT_CONFIRMED);
        }
        if (header.getVersion() != expectedVersion) {
            throw new ApiException(ApiErrorCode.SETTLEMENT_VERSION_CONFLICT);
        }
        return new Mutation(header, actors);
    }

    private List<PayableTask> currentCandidates(Settlement header) {
        return queries.candidates(header.getWorkspaceId(), header.getWorkerMemberId(), header.getSettlementId(),
                new DateRange(header.getPeriodStart(), header.getPeriodEnd()));
    }

    private static Map<Long, ItemRow> byTask(List<ItemRow> rows) {
        Map<Long, ItemRow> result = new LinkedHashMap<>();
        rows.forEach(row -> result.put(row.item().getProjectTaskId(), row));
        return result;
    }

    private static boolean samePayable(ItemRow existing, PayableTask candidate) {
        return existing != null && existing.item().getAmountSnapshot().compareTo(candidate.amount()) == 0
                && Objects.equals(existing.item().getCompletedAtSnapshot(), candidate.completedAt());
    }

    private void reserve(long settlementId, PayableTask candidate) {
        try {
            items.save(new SettlementItem(settlementId, candidate.taskId(), candidate.amount(),
                    candidate.completedAt()));
        } catch (DataIntegrityViolationException exception) {
            if (PersistenceConstraints.matches(exception, "uq_settlement_items_project_task_id")) {
                throw new ApiException(ApiErrorCode.SETTLEMENT_TASK_CONFLICT);
            }
            throw exception;
        }
    }

    private static void requireCandidates(List<PayableTask> candidates) {
        if (candidates.isEmpty()) {
            throw new ApiException(ApiErrorCode.SETTLEMENT_NO_PAYABLE_TASKS);
        }
    }

    private static BigDecimal total(List<PayableTask> candidates) {
        BigDecimal total = candidates.stream().map(PayableTask::amount).reduce(ZERO, BigDecimal::add);
        if (total.compareTo(MAXIMUM_TOTAL) > 0) {
            throw ApiException.withMessage(ApiErrorCode.INVALID_INPUT_VALUE,
                    "정산 합계가 허용 범위를 초과합니다. 정산 기간을 나눠 주세요.");
        }
        return total;
    }

    private void notify(Mutation mutation, String message) {
        Locked access = mutation.access();
        Settlement settlement = mutation.settlement();
        notifications.settlementUpdate(access.worker().getUserId(), access.actor().getUserId(),
                settlement.getWorkspaceId(), settlement.getSettlementId(), access.actor().getUser().getName(), message);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }

    private static ApiException notFound() {
        return new ApiException(ApiErrorCode.SETTLEMENT_NOT_FOUND);
    }

    private record Mutation(Settlement settlement, Locked access) {
    }
}
