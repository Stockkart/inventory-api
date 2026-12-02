package com.inventory.plan.service.order;

import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.model.PricedCart;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Runs every {@link OrderReservationHandler} together.
 */
@Component
@Slf4j
public class OrderReservations {

  @Autowired(required = false)
  private List<OrderReservationHandler> handlers = new ArrayList<>();

  @Autowired
  private PaymentOrderStateService stateService;

  /** On failure, what was already reserved is released before rethrowing. */
  public void reserve(PlanPaymentOrder order, PricedCart cart) {
    List<OrderReservationHandler> taken = new ArrayList<>();
    try {
      for (OrderReservationHandler handler : handlers) {
        handler.reserve(order, cart);
        taken.add(handler);
      }
    } catch (RuntimeException e) {
      taken.forEach(handler -> releaseQuietly(handler, order));
      throw e;
    }
  }

  /**
   * Gives back what an order that has just ended unpaid holds, only if it is still ended and was
   * not released before (see {@link PaymentOrderStateService#markReservationsReleased}). Call after
   * moving the order to an ended status.
   */
  public boolean releaseEnded(PlanPaymentOrder order, Instant now) {
    if (!stateService.markReservationsReleased(order.getId(), now)) {
      return false;
    }
    release(order);
    return true;
  }

  /** Releases unconditionally; for a checkout that failed before its order was ever open. */
  public void release(PlanPaymentOrder order) {
    handlers.forEach(handler -> releaseQuietly(handler, order));
  }

  /**
   * Takes back, for a late payment, what the order held before it ended. Never refuses (see
   * {@link OrderReservationHandler#reacquire}); a handler that throws is logged and the rest still run.
   */
  public void reacquire(PlanPaymentOrder order) {
    for (OrderReservationHandler handler : handlers) {
      try {
        handler.reacquire(order);
      } catch (RuntimeException e) {
        log.error("Reacquiring {} for late-paid order {} failed; granting anyway: {}",
            handler.getClass().getSimpleName(), order.getId(), e.getMessage(), e);
      }
    }
  }

  private static void releaseQuietly(OrderReservationHandler handler, PlanPaymentOrder order) {
    try {
      handler.release(order);
    } catch (RuntimeException e) {
      log.error("Releasing {} for order {} failed and needs an operator: {}",
          handler.getClass().getSimpleName(), order.getId(), e.getMessage(), e);
    }
  }
}
