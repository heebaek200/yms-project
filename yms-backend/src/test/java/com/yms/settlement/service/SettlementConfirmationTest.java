package com.yms.settlement.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.notification.service.NotificationService;
import com.yms.settlement.dto.SettlementFilter.DateRange;
import com.yms.settlement.entity.Settlement;
import com.yms.settlement.entity.SettlementItem;
import com.yms.settlement.repository.SettlementItemRepository;
import com.yms.settlement.repository.SettlementQueries;
import com.yms.settlement.repository.SettlementQueries.ItemRow;
import com.yms.settlement.repository.SettlementQueries.PayableTask;
import com.yms.settlement.repository.SettlementRepository;
import com.yms.settlement.service.SettlementAccess.Locked;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SettlementConfirmationTest {
    private static final long WORKSPACE = 201;
    private static final long ADMIN = 101;
    private static final long WORKER = 302;
    private static final long SETTLEMENT = 901;
    private static final long TASK = 906;
    private static final Instant NOW = Instant.parse("2026-12-12T07:00:00Z");
    private static final DateRange PERIOD = new DateRange(LocalDate.parse("2026-12-01"),
            LocalDate.parse("2026-12-30"));
    private static final BigDecimal AMOUNT = new BigDecimal("120.50");

    private final SettlementAccess access = mock(SettlementAccess.class);
    private final SettlementRepository settlements = mock(SettlementRepository.class);
    private final SettlementItemRepository items = mock(SettlementItemRepository.class);
    private final SettlementQueries queries = mock(SettlementQueries.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final SettlementWriteService writes = new SettlementWriteService(access, settlements, items, queries,
            mock(SettlementReadService.class), notifications, Clock.fixed(NOW, ZoneOffset.UTC));
    private final Settlement draft = Settlement.draft(WORKSPACE, WORKER, PERIOD.start(), PERIOD.end(), AMOUNT, 301, NOW);

    @BeforeEach
    void startWithAnAuthorizedDraft() {
        ReflectionTestUtils.setField(draft, "settlementId", SETTLEMENT);
        when(settlements.workerFor(WORKSPACE, SETTLEMENT)).thenReturn(Optional.of(WORKER));
        when(settlements.findForWrite(WORKSPACE, SETTLEMENT)).thenReturn(Optional.of(draft));
        when(access.lock(WORKSPACE, ADMIN, WORKER)).thenReturn(new Locked(null, null));
    }

    @Test
    void rejectsStaleConfirmationBeforeLockingTaskCandidates() {
        expectConfirmError(2, ApiErrorCode.SETTLEMENT_VERSION_CONFLICT);

        verifyNoInteractions(queries, notifications, items);
        verify(settlements, never()).flush();
        assertThat(draft.getStatus()).isEqualTo("DRAFT");
    }

    @Test
    void matchingEmptyCandidateAndItemSetsStillCannotBeConfirmed() {
        when(queries.candidates(WORKSPACE, WORKER, SETTLEMENT, PERIOD)).thenReturn(List.of());
        when(queries.items(SETTLEMENT)).thenReturn(List.of());

        expectConfirmError(1, ApiErrorCode.SETTLEMENT_NO_PAYABLE_TASKS);

        verifyNoInteractions(notifications, items);
        verify(settlements, never()).flush();
        assertThat(draft.getStatus()).isEqualTo("DRAFT");
    }

    @Test
    void rechecksCompletionTimeUnderLockEvenWhenTheTaskAndAmountDidNotChange() {
        Instant finished = NOW.minusSeconds(240);
        PayableTask prior = candidate(finished);
        PayableTask latest = candidate(finished.plusSeconds(1));
        SettlementItem item = new SettlementItem(SETTLEMENT, TASK, AMOUNT, finished);
        when(queries.candidates(WORKSPACE, WORKER, SETTLEMENT, PERIOD))
                .thenReturn(List.of(prior)).thenReturn(List.of(latest));
        when(queries.items(SETTLEMENT)).thenReturn(List.of(new ItemRow(item, 601L, "Original project", null, "Editing")));

        expectConfirmError(1, ApiErrorCode.SETTLEMENT_RECALCULATION_REQUIRED);

        InOrder locked = inOrder(queries);
        locked.verify(queries).candidates(WORKSPACE, WORKER, SETTLEMENT, PERIOD);
        locked.verify(queries).lockSnapshotSources(List.of(prior));
        locked.verify(queries).candidates(WORKSPACE, WORKER, SETTLEMENT, PERIOD);
        assertThat(item.getCompletedAtSnapshot()).isEqualTo(finished);
        assertThat(item.getProjectTitleSnapshot()).isNull();
        assertThat(draft.getVersion()).isOne();
        verifyNoInteractions(notifications, items);
    }

    private void expectConfirmError(long version, ApiErrorCode code) {
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> writes.confirm(WORKSPACE, ADMIN, SETTLEMENT, version))
                .satisfies(error -> assertThat(error.code()).isEqualTo(code));
    }

    private static PayableTask candidate(Instant completed) {
        return new PayableTask(TASK, 601L, 505L, "Original project", "Editing", completed, AMOUNT);
    }
}
