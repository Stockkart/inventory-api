package com.inventory.plan.service.order;

import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.repository.PlanPaymentOrderRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Grants a paid order: PAID → FULFILLED. Runs straight after the payment is confirmed (verify or
 * webhook). One attempt claims the order (claimedAt, status stays PAID), applies every
 * {@link OrderFulfilmentStep}, and completes it. An attempt that fails or crashes leaves the order
 * PAID; {@link PaidOrderRecovery} retries it when the app next starts. After {@link #maxAttempts}
 * the order is parked in FULFILMENT_FAILED for an operator. A step that throws
 * {@link OrderNotFulfillableException} parks it there at once.
 */
@Service
@Slf4j
public class OrderFulfilmentService {

  @Autowired
  private PaymentOrderStateService stateService;

  @Autowired
  private PlanPaymentOrderRepository orderRepository;

  @Autowired
  private OrderReservations reservations;

  @Autowired(required = false)
  private List<OrderFulfilmentStep> steps = new ArrayList<>();

  @Value("${plan.checkout.claim-lease-minutes:5}")
  long claimLeaseMinutes = 5;

  @Value("${plan.checkout.max-fulfilment-attempts:3}")
  int maxAttempts = 3;

  Clock clock = Clock.systemUTC();

  /** Fulfils the order if it is claimable, and returns it as it stands afterwards. */
  public PlanPaymentOrder fulfil(String orderId) {
    Instant now = now();
    Optional<PlanPaymentOrder> claimed = stateService.claim(orderId, now, lease());
    if (claimed.isEmpty()) {
      return load(orderId);
    }
    PlanPaymentOrder order = claimed.get();
    Instant claimedAt = order.getClaimedAt();

    // A late payment is honoured at the price it paid: what its order held (vouchers, wallet
    // credit) is taken again, never refused. Holds that were never released need nothing.
    if (order.isLatePayment() && order.getReservationsReleasedAt() != null) {
      reservations.reacquire(order);
    }

    try {
      for (OrderFulfilmentStep step : steps) {
        step.apply(order);
      }
    } catch (OrderNotFulfillableException e) {
      // Retrying cannot help: park it for an operator refund now.
      stateService.failFulfilment(orderId, claimedAt, e.getMessage(), now());
      log.error("Order {} for shop {} needs an operator: {}", orderId, order.getShopId(), e.getMessage());
      return load(orderId);
    } catch (RuntimeException e) {
      String reason = describe(e);
      if (order.getFulfilmentAttempts() >= maxAttempts) {
        stateService.failFulfilment(orderId, claimedAt, reason, now());
        log.error("Order {} for shop {} failed fulfilment {} times and needs an operator: {}",
            orderId, order.getShopId(), order.getFulfilmentAttempts(), reason, e);
      } else {
        stateService.recordAttemptFailure(orderId, claimedAt, reason, now());
        log.warn("Order {} fulfilment attempt {} failed; retried on the next startup: {}",
            orderId, order.getFulfilmentAttempts(), reason, e);
      }
      return load(orderId);
    }

    if (!stateService.complete(orderId, claimedAt, now())) {
      log.warn("Order {} claim was taken over before completion; the other attempt finishes it", orderId);
    }
    return load(orderId);
  }

  private PlanPaymentOrder load(String orderId) {
    return orderRepository.findById(orderId)
        .orElseThrow(() -> new ResourceNotFoundException("Plan payment order", "id", orderId));
  }

  private Duration lease() {
    return Duration.ofMinutes(claimLeaseMinutes);
  }

  /** Millisecond precision, so the stored claim compares equal after a Mongo round trip. */
  private Instant now() {
    return clock.instant().truncatedTo(ChronoUnit.MILLIS);
  }

  private static String describe(RuntimeException e) {
    return e.getClass().getSimpleName() + ": " + e.getMessage();
  }
}
