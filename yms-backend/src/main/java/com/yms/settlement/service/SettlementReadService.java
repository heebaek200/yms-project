package com.yms.settlement.service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.settlement.dto.SettlementDtos.AdminDetail;
import com.yms.settlement.dto.SettlementDtos.AdminSummary;
import com.yms.settlement.dto.SettlementDtos.Candidate;
import com.yms.settlement.dto.SettlementDtos.Item;
import com.yms.settlement.dto.SettlementDtos.MyDetail;
import com.yms.settlement.dto.SettlementDtos.MySummary;
import com.yms.settlement.dto.SettlementDtos.Page;
import com.yms.settlement.dto.SettlementFilter;
import com.yms.settlement.dto.SettlementFilter.DateRange;
import com.yms.settlement.entity.Settlement;
import com.yms.settlement.repository.SettlementQueries;
import com.yms.settlement.repository.SettlementQueries.HeaderPage;
import com.yms.settlement.repository.SettlementQueries.HeaderRow;
import com.yms.settlement.repository.SettlementQueries.ItemRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 관리자와 개인 정산을 별도의 권한 범위와 응답으로 조회한다. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class SettlementReadService {
    private final SettlementAccess access;
    private final SettlementQueries queries;

    /** 정산의 조회 범위와 표시용 조회에 연결한다. */
    public SettlementReadService(SettlementAccess access, SettlementQueries queries) {
        this.access = access;
        this.queries = queries;
    }

    /** 관리자에게 제작팀의 정산 목록과 현재 적용한 페이지를 보여 준다. */
    public Page<AdminSummary> adminList(long workspaceId, long userId, SettlementFilter filter) {
        access.admin(workspaceId, userId);
        HeaderPage page = queries.page(workspaceId, filter);
        Map<Long, Long> counts = counts(page);
        List<AdminSummary> items = page.rows().stream()
                .map(row -> adminSummary(row, counts.getOrDefault(row.settlement().getSettlementId(), 0L))).toList();
        return new Page<>(items, page.total(), page.page(), page.size());
    }

    /** 관리자에게 선택 정산의 지급 내역과 상태 이력을 보여 준다. */
    public AdminDetail adminDetail(long workspaceId, long userId, long settlementId) {
        access.admin(workspaceId, userId);
        return current(workspaceId, settlementId);
    }

    /** 지급 후보의 작업자별 작업 수와 예상액을 예약 없이 반환한다. */
    public List<Candidate> candidates(long workspaceId, long userId, DateRange period) {
        access.admin(workspaceId, userId);
        return queries.workerTotals(workspaceId, period).stream()
                .map(total -> new Candidate(total.workerId(), total.name(), total.status(), total.taskCount(),
                        money(total.amount()))).toList();
    }

    /** 멤버에게 현재 제작팀의 본인 정산만 조회한다. */
    public Page<MySummary> myList(long workspaceId, long userId, SettlementFilter filter) {
        long workerId = access.worker(workspaceId, userId);
        HeaderPage page = queries.page(workspaceId, filter.forWorker(workerId));
        Map<Long, Long> counts = counts(page);
        List<MySummary> items = page.rows().stream()
                .map(row -> mySummary(row.settlement(), counts.getOrDefault(row.settlement().getSettlementId(), 0L)))
                .toList();
        return new Page<>(items, page.total(), page.page(), page.size());
    }

    /** 다른 작업자에게 귀속된 상세는 보이지 않도록 현재 멤버십을 범위에 적용한다. */
    public MyDetail myDetail(long workspaceId, long userId, long settlementId) {
        long workerId = access.worker(workspaceId, userId);
        Settlement header = header(workspaceId, settlementId, workerId).settlement();
        List<Item> items = items(header);
        return new MyDetail(header.getSettlementId(), header.getPeriodStart(), header.getPeriodEnd(),
                header.getStatus(), items.size(), money(header.getTotalAmount()), items);
    }

    AdminDetail current(long workspaceId, long settlementId) {
        HeaderRow row = header(workspaceId, settlementId, null);
        Settlement header = row.settlement();
        return new AdminDetail(header.getSettlementId(), header.getWorkerMemberId(), row.workerName(),
                row.memberStatus(), header.getPeriodStart(), header.getPeriodEnd(), header.getStatus(),
                money(header.getTotalAmount()), header.getVersion(), row.createdByName(), header.getCreatedAt(),
                row.confirmedByName(), header.getConfirmedAt(), row.paidByName(), header.getPaidAt(), items(header));
    }

    static Item displayItem(ItemRow row, boolean draft) {
        return new Item(row.item().getSettlementItemId(), row.item().getProjectTaskId(), row.projectId(),
                draft ? row.projectTitle() : row.item().getProjectTitleSnapshot(), row.projectDeletedAt() != null,
                draft ? row.taskTypeName() : row.item().getTaskTypeNameSnapshot(), row.item().getCompletedAtSnapshot(),
                money(row.item().getAmountSnapshot()));
    }

    static String money(BigDecimal amount) {
        return amount.setScale(2).toPlainString();
    }

    private HeaderRow header(long workspaceId, long id, Long workerId) {
        return queries.header(workspaceId, id, workerId)
                .orElseThrow(() -> new ApiException(ApiErrorCode.SETTLEMENT_NOT_FOUND));
    }

    private List<Item> items(Settlement header) {
        boolean draft = "DRAFT".equals(header.getStatus());
        return queries.items(header.getSettlementId()).stream().map(row -> displayItem(row, draft)).toList();
    }

    private Map<Long, Long> counts(HeaderPage page) {
        return queries.itemCounts(page.rows().stream().map(row -> row.settlement().getSettlementId()).toList());
    }

    private static AdminSummary adminSummary(HeaderRow row, long count) {
        Settlement header = row.settlement();
        return new AdminSummary(header.getSettlementId(), header.getWorkerMemberId(), row.workerName(),
                row.memberStatus(), header.getPeriodStart(), header.getPeriodEnd(), header.getStatus(),
                money(header.getTotalAmount()), header.getVersion(), row.createdByName(), header.getCreatedAt(),
                row.confirmedByName(), header.getConfirmedAt(), row.paidByName(), header.getPaidAt(), count);
    }

    private static MySummary mySummary(Settlement header, long count) {
        return new MySummary(header.getSettlementId(), header.getPeriodStart(), header.getPeriodEnd(),
                header.getStatus(), count, money(header.getTotalAmount()));
    }
}
