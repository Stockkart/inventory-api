package com.inventory.plugins.cafe.domain;

import com.inventory.pluginengine.kot.CafeOrderType;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One printed kitchen ticket: the immutable kitchen snapshot.
 *
 * <p>Lines are snapshotted rather than referenced because a reprint must reproduce what the kitchen
 * actually received, even after later rounds or a void changed the order.
 */
@Data
@Document(collection = "cafe_kots")
// Indexes are created by hand before deploy (see README, Cafe KOT). The three queries on this
// collection: findByIdAndShopId, served by _id; findByShopIdAndPunchId, served by shop_punch;
// findByShopIdAndPurchaseIdOrderByCreatedAtDesc, served by shop_purchase_created, so listing a
// bill's tickets reads only that bill's tickets, already in order.
@CompoundIndexes({
  @CompoundIndex(name = "shop_punch", def = "{'shopId': 1, 'punchId': 1}"),
  @CompoundIndex(
      name = "shop_purchase_created",
      def = "{'shopId': 1, 'purchaseId': 1, 'createdAt': -1}")
})
public class CafeKot {

  @Id private String id;

  private String shopId;

  private String purchaseId;
  private Integer kotNo;
  private String department;

  /**
   * Whether this ticket sends food or stops it. Null on tickets written by the running-order path,
   * which are all ISSUE by construction.
   *
   * <p>This is the cafe-side carrier of the {@code KotStamp} distinction: {@code KotStamp} lives in
   * {@code core/documentservice}, which this module does not depend on, so the printing side maps
   * {@link CafeKotKind#CANCEL} to {@code KotStamp.CANCELLED}.
   */
  private CafeKotKind kind;

  private Integer roundNo;
  private CafeKotStatus status;

  /** Dine-in table the cart was punched for, frozen from the purchase. Free text; no registry. */
  private String tableLabel;

  /** Daily order token the cart was punched for, frozen from the purchase. */
  private String tokenNo;

  /** Dine in or take away. Null on tickets from before order types: dine in. */
  private CafeOrderType orderType;

  private List<CafeKotLine> lines = new ArrayList<>();
  private Integer reprintCount = 0;

  /**
   * The {@code Idempotency-Key} of the last reprint that bumped {@link #reprintCount}. A retry of
   * that same key is a replay and must not increment again. Punch idempotency stays on the
   * purchase; this field is only the reprint stamp.
   */
  private String reprintIdempotencyKey;

  /**
   * The operation that produced this ticket: the {@code punchId} of the punch whose deltas it
   * carries. An ISSUE and a CANCEL slip from the same punch share it, and are told apart by
   * {@code kind} — which is also what makes the ticket id {@code punchId:department:kind}
   * unique. A take-away ticket adds {@code :TAKE_AWAY}, so one press can print both types.
   *
   * <p>Idempotency lives on the punch record embedded on the {@code Purchase}, never here: one
   * punch creates one ticket per department, so a unique key on this document could not be unique
   * across them.
   *
   * <p>It is also the first segment of the ticket's {@code _id}
   * ({@code {punchId}:{department}:{kind}}), which is what makes ticket creation idempotent by
   * construction — and what lets a recovery ask the repository which tickets this punch already
   * wrote <b>before</b> it allocates a single {@code kotNo}.
   */
  private String punchId;

  private String businessDate;
  private Instant createdAt;
  private String createdBy;
}
