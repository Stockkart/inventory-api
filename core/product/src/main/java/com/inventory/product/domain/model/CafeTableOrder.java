package com.inventory.product.domain.model;

import com.inventory.pluginengine.kot.CafeOrderType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One order a guest placed from a table's QR. It waits here, not on a bill, until the cashier
 * prints its KOT. Amount, paid and balance are never stored: they are derived on read from
 * {@code items} and the payment lists, so they cannot drift from the lines.
 */
@Data
@Document(collection = "cafe_table_orders")
// Indexes are created by hand before deploy (cafe-qr-indexes-*.py): {shopId, idempotencyKey}
// unique, {shopId, status, createdAt} for the queue, {groupId, createdAt}, {tableId, status}.
@CompoundIndexes({
  @CompoundIndex(name = "shop_idem", def = "{'shopId': 1, 'idempotencyKey': 1}", unique = true),
  @CompoundIndex(name = "shop_status_created", def = "{'shopId': 1, 'status': 1, 'createdAt': 1}"),
  @CompoundIndex(name = "group_created", def = "{'groupId': 1, 'createdAt': 1}"),
  @CompoundIndex(name = "table_status", def = "{'tableId': 1, 'status': 1}")
})
public class CafeTableOrder {
  @Id private String id;
  @Version private Long version;
  private String shopId;
  private String tableId;
  /** Frozen: a rename later does not change what the kitchen already read. */
  private String tableName;
  private String groupId;
  /** Daily number, 1, 2, 3..., per shop. */
  private int orderNo;
  private String customerName;
  private String customerPhone;
  private String idempotencyKey;
  /** True when placing this order returned the session secret (it opened or joined the session); only such an order may hand it back. */
  private boolean opensGroup;
  /** Lines as priced when placed: price and GST mode stay exactly as the guest saw them. */
  private List<PurchaseItem> items = new ArrayList<>();
  /** Dine in or take away. Null on orders from before order types: dine in. */
  private CafeOrderType orderType;
  /** Null without one. Its use is counted against this order and given back if it is rejected. */
  private OrderVoucher voucher;
  private CafeTableOrderStatus status;
  private List<Payment> payments = new ArrayList<>();
  private List<Refund> refunds = new ArrayList<>();
  private String rejectReason;
  private String rejectedBy;
  private Instant rejectedAt;
  private Instant paidClaimedAt;
  /** The money was taken after the stock had gone; the order cannot go to the kitchen, only be refunded. */
  private boolean soldOut;
  private String purchaseId;
  private String punchId;
  /** Paid money covers the amount: the order is billed on its own, not on the table's bill. */
  private boolean paidInFull;
  /** The id its own bill has, chosen at the kitchen claim so a retry finds the same bill. */
  private String ownBillId;
  /** Its own bill is not completed yet. */
  private boolean billDue;
  /** When its ticket was first handed to a printer; a later print says REPRINT. */
  private Instant kotPrintedAt;
  /** One Print KOT press on a table's bill in Sell, kept for Cooking; no guest placed it. */
  private boolean counter;
  /** The token on a counter order's ticket. */
  private String tokenNo;
  /** Presses that took dishes back off this counter order, so a repeated press does it once. */
  private List<String> cancelPunchIds = new ArrayList<>();
  /**
   * The table's shared bill that was paid with this order on it, when the guests stayed on for
   * their food. The session may have another shared bill since, which this order is not part of.
   */
  private String settledBillId;
  /** Null while cooking. */
  private Instant deliveredAt;
  private Instant createdAt;
  private Instant updatedAt;

  @Data
  public static class Payment {
    private String mode;
    private BigDecimal amount;
    private String confirmedBy;
    private Instant confirmedAt;
    /** Cash legs only, when entered: what the customer handed over. Null = exact cash. */
    private BigDecimal cashReceived;
    /** cashReceived minus this leg's amount, handed back; null when cashReceived is null. */
    private BigDecimal changeReturned;
  }

  @Data
  public static class Refund {
    private String mode;
    private BigDecimal amount;
    private String by;
    private Instant at;
    private String reason;
  }
}
