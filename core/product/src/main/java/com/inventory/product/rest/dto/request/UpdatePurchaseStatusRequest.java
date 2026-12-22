package com.inventory.product.rest.dto.request;

import com.inventory.product.domain.model.enums.PurchaseStatus;
import java.math.BigDecimal;
import lombok.Data;

@Data
public class UpdatePurchaseStatusRequest {
  private String purchaseId;
  private PurchaseStatus status; // PENDING or COMPLETED
  private String paymentMethod; // Optional, defaults to "CASH" if not provided
  /** Cash collected at checkout (split-aware). */
  private BigDecimal cashAmount;
  /** Online / UPI / card collected at checkout (split-aware). */
  private BigDecimal onlineAmount;
  /** Amount posted to customer credit ledger (split-aware). */
  private BigDecimal creditAmount;
  /** Legacy paid-now on credit sales (cash + online); prefer explicit split fields. */
  private BigDecimal creditPaidAmount;
  /** Optional: cash the customer handed over, when it is more than the cash due. Change is computed. */
  private BigDecimal cashReceived;

  /**
   * A copy to settle with. Settling fills the split in (prepaid table money, defaults), and a write
   * conflict runs the whole settlement again: each attempt must start from what the caller sent.
   */
  public UpdatePurchaseStatusRequest copy() {
    UpdatePurchaseStatusRequest copy = new UpdatePurchaseStatusRequest();
    copy.purchaseId = purchaseId;
    copy.status = status;
    copy.paymentMethod = paymentMethod;
    copy.cashAmount = cashAmount;
    copy.onlineAmount = onlineAmount;
    copy.creditAmount = creditAmount;
    copy.creditPaidAmount = creditPaidAmount;
    copy.cashReceived = cashReceived;
    return copy;
  }
}

