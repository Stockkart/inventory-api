package com.inventory.plan.service.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.plan.domain.model.PlanPaymentOrder;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.scheduling.TaskScheduler;

/** On startup, every PAID order is granted now, or after its lease if another attempt may hold it. */
@ExtendWith(MockitoExtension.class)
class PaidOrderRecoveryTest {

  private static final Instant NOW = Instant.parse("2026-11-29T10:00:00Z");

  @Mock private PaymentOrderStateService stateService;
  @Mock private OrderFulfilmentService fulfilmentService;
  @Mock private TaskScheduler taskScheduler;
  @InjectMocks private PaidOrderRecovery recovery;

  @BeforeEach
  void setUp() {
    recovery.clock = Clock.fixed(NOW, ZoneOffset.UTC);
  }

  @Test
  void grantsUnclaimedAndStaleClaimedOrdersAtOnce() {
    when(stateService.findPaidNotFulfilled(isNull(), anyInt()))
        .thenReturn(List.of(order("a", null), order("b", NOW.minusSeconds(600))));

    assertThat(recovery.recover()).isEqualTo(2);

    verify(fulfilmentService).fulfil("a");
    verify(fulfilmentService).fulfil("b");
    verify(taskScheduler, never()).schedule(any(Runnable.class), any(Instant.class));
  }

  @Test
  void aFreshClaimIsRetriedOnceItsLeaseRunsOut() {
    Instant claimedAt = NOW.minusSeconds(60);
    when(stateService.findPaidNotFulfilled(isNull(), anyInt())).thenReturn(List.of(order("c", claimedAt)));

    recovery.recover();

    ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
    verify(taskScheduler).schedule(task.capture(), eq(claimedAt.plusSeconds(5 * 60 + 1)));
    verify(fulfilmentService, never()).fulfil("c");
    task.getValue().run();
    verify(fulfilmentService).fulfil("c");
  }

  @Test
  void pagesThroughEveryPaidOrder() {
    List<PlanPaymentOrder> full = orders(PaidOrderRecovery.BATCH);
    String lastId = full.get(full.size() - 1).getId();
    when(stateService.findPaidNotFulfilled(isNull(), anyInt())).thenReturn(full);
    when(stateService.findPaidNotFulfilled(eq(lastId), anyInt())).thenReturn(List.of(order("z", null)));

    assertThat(recovery.recover()).isEqualTo(PaidOrderRecovery.BATCH + 1);

    verify(fulfilmentService).fulfil("z");
  }

  @Test
  void oneFailingOrderDoesNotStopTheRest() {
    when(stateService.findPaidNotFulfilled(isNull(), anyInt()))
        .thenReturn(List.of(order("a", null), order("b", null)));
    doThrow(new IllegalStateException("mongo down")).when(fulfilmentService).fulfil("a");

    recovery.onStartup();

    verify(fulfilmentService).fulfil("b");
  }

  private static PlanPaymentOrder order(String id, Instant claimedAt) {
    PlanPaymentOrder order = new PlanPaymentOrder();
    order.setId(id);
    order.setClaimedAt(claimedAt);
    return order;
  }

  private static List<PlanPaymentOrder> orders(int n) {
    return new ArrayList<>(IntStream.range(0, n).mapToObj(i -> order(String.format("o%04d", i), null)).toList());
  }
}
