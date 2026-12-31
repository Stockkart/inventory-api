package com.inventory.product.rest.dto.response;

import com.inventory.pluginengine.kot.CafeOrderType;
import com.inventory.product.domain.model.CafeTableOrderStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import lombok.Data;

/** A QR order as the cashier sees it. Every money field is derived on read. */
@Data
public class CafeQrCashierOrderResponse {
  private String id;
  private int orderNo;
  private String tableId;
  private String tableName;
  private String groupId;
  /** Never null; the queue shows a badge for take away only. */
  private CafeOrderType orderType;
  private CafeTableOrderStatus status;
  private String customerName;
  private String customerPhone;
  /** The shop customer this phone matches, if any. Shown as a badge; never creates one. */
  private String existingCustomerId;
  private String existingCustomerName;
  private List<Line> lines;
  private BigDecimal amount;
  private BigDecimal paid;
  /** amount − paid. Positive: collect this much more. Negative: return that much. */
  private BigDecimal balance;
  /** How {@code paid} was paid, by mode; never negative, always sums to {@code paid}. */
  private List<PaidPart> paidBreakdown;
  /** "live" every held lot is still held, "expired" at least one is not, "none" no held lots. */
  private String holdState;
  private String rejectReason;
  private Instant createdAt;
  private Instant paidClaimedAt;
  /** The last payment the cashier recorded: how and when (cafe-dine-in-ux G5); null when none. */
  private String lastPaymentMode;
  private Instant lastPaidAt;
  private String purchaseId;
  /** KOT claimed but not finished: the screen offers "Retry KOT" and reject. */
  private boolean kotPending;
  /** Paid, but the stock was gone when the cashier took the money: refund the paid amount. */
  private boolean soldOut;
  /** The voucher the customer applied, already out of {@code amount}; null without one. */
  private String voucherCode;
  private BigDecimal voucherDiscount;

  @Data
  public static class PaidPart {
    private String mode;
    private BigDecimal amount;
  }

  @Data
  public static class Line {
    private String sellableRef;
    private String name;
    private int quantity;
    private BigDecimal unitPrice;
    /** The line's amount as the bill computes it. */
    private BigDecimal lineTotal;
    private String note;
    /** Chosen extras, in group-then-option order; null when none. Their price is inside unitPrice. */
    private List<Extra> extras;
  }

  @Data
  public static class Extra {
    private String name;
    private BigDecimal price;
  }
  /** Null while cooking. */
  private Instant deliveredAt;
  /** Its bill is completed, so it can be reprinted and money goes back only as a return. */
  private boolean billed;
  /** Punched by the cashier in Sell, not ordered by a guest. */
  private boolean counter;
  /** The token on a counter order's ticket. */
  private String tokenNo;
  /** Billed on the table's shared bill, which is paid; {@code purchaseId} is that bill. */
  private boolean tableBillPaid;
  /** The completed bill's invoice number; null until it is billed. */
  private String invoiceNo;
}
