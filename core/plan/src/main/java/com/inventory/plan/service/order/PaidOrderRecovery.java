package com.inventory.plan.service.order;

import com.inventory.plan.domain.model.PlanPaymentOrder;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;

/**
 * Finishes paid orders whose plan was never granted, once, when the app starts.
 *
 * <p>A paid order is granted in the same request that confirmed the payment. If the server died
 * between PAID and FULFILLED, or the grant failed, the order is left PAID; this picks it up on the
 * next startup. An order whose claim is still fresh (another instance may be granting it, or this
 * one crashed less than a lease ago) is retried once the lease has run out.
 */
@Component
@Slf4j
public class PaidOrderRecovery {

  static final int BATCH = 200;

  @Autowired
  private PaymentOrderStateService stateService;

  @Autowired
  private OrderFulfilmentService fulfilmentService;

  @Autowired
  private TaskScheduler taskScheduler;

  @Value("${plan.checkout.claim-lease-minutes:5}")
  long claimLeaseMinutes = 5;

  Clock clock = Clock.systemUTC();

  @EventListener(ApplicationReadyEvent.class)
  public void onStartup() {
    try {
      recover();
    } catch (RuntimeException e) {
      log.error("Paid order recovery failed: {}", e.getMessage(), e);
    }
  }

  /** Returns how many paid orders it found; each is granted now or scheduled for after its lease. */
  int recover() {
    Instant now = clock.instant();
    Duration lease = Duration.ofMinutes(claimLeaseMinutes);
    int found = 0;
    String afterId = null;
    while (true) {
      List<PlanPaymentOrder> page = stateService.findPaidNotFulfilled(afterId, BATCH);
      for (PlanPaymentOrder order : page) {
        found++;
        Instant claimedAt = order.getClaimedAt();
        if (claimedAt == null || !claimedAt.plus(lease).isAfter(now)) {
          fulfilQuietly(order.getId());
        } else {
          Instant retryAt = claimedAt.plus(lease).plusSeconds(1);
          taskScheduler.schedule(() -> fulfilQuietly(order.getId()), retryAt);
        }
      }
      if (page.size() < BATCH) {
        break;
      }
      afterId = page.get(page.size() - 1).getId();
    }
    if (found > 0) {
      log.warn("Found {} paid plan order(s) not granted at startup; granting them", found);
    }
    return found;
  }

  private void fulfilQuietly(String orderId) {
    try {
      fulfilmentService.fulfil(orderId);
    } catch (RuntimeException e) {
      log.error("Granting paid order {} at startup failed: {}", orderId, e.getMessage(), e);
    }
  }
}
