package com.inventory.product.domain.model;

import com.inventory.pluginengine.kot.CafeOrderType;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.Data;

/**
 * One press of Print KOT, embedded on the Purchase.
 *
 * <p>It is appended by the same atomic write that advances the lines, so there is never a
 * state where a line's kotSentQuantity has moved but the delta that moved it is lost.
 */
@Data
public class CafeKotPunch {
  private String punchId;
  private String idempotencyKey;
  private List<CafeKotPunchDelta> deltas = new ArrayList<>();
  private List<String> kotIds = new ArrayList<>();
  private CafeKotPunchStatus status;
  private Instant createdAt;
  private String createdBy;
  /** What the press was for. Null on punches from before order types: dine in. */
  private CafeOrderType orderType;

  /**
   * When staff marked this round's food served; null while it is with the kitchen. A counter
   * round only: a phone order's round (key {@code qr-…}) is served when its order is delivered.
   * One Served press stamps every round it marks with the same instant, so undo finds them by it.
   * (cafe-dine-in-ux F3)
   */
  private Instant servedAt;

  private String servedBy;
}
