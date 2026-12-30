package com.inventory.product.rest.dto.response;

import com.inventory.product.domain.model.CafeTableGroupStatus;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.Data;

/** A session at a table: the targets of "move order" and "merge", and the prepaid-unsettled list. */
@Data
public class CafeQrGroupResponse {
  private String id;
  private String tableId;
  private String tableName;
  private String customerName;
  private String customerPhone;
  private String purchaseId;
  /** Tells sessions with no customer name apart. */
  private Instant openedAt;
  private CafeTableGroupStatus status;
  /** The session's bill total; null until its first KOT makes the bill. */
  private BigDecimal billTotal;
  /** Confirmed payments minus refunds of the session's orders that are not rejected. */
  private BigDecimal prepaidAmount;
  /** billTotal − prepaidAmount (positive: collect, negative: return); null while there is no bill. */
  private BigDecimal balanceDue;
}
