package com.inventory.plan.rest.dto.response;

import java.math.BigDecimal;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Totals of the filtered transaction set, worked out the Revenue MIS way (not summed from the rows):
 * {@code count} to {@code discounts} cover sold orders dated in the range by {@code dateBy};
 * {@code refunded} covers orders refunded in the range. With {@code dateBy = paid} and no other filter
 * they equal Revenue MIS for the same range. Legacy rows have their own totals and grants are only
 * counted; neither is in {@code charged}, {@code refunded} or {@code net}.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditTransactionTotals {
  private long count;
  private BigDecimal charged;
  private BigDecimal taxable;
  private BigDecimal gst;
  /** Sold orders in {@code count} whose GST split was worked out from the amount. */
  private long gstEstimatedRows;
  private BigDecimal refunded;
  /** {@code charged − refunded}. */
  private BigDecimal net;
  private BigDecimal walletUsed;
  private BigDecimal discounts;
  /** Legacy rows created in the range and not refunded. */
  private BigDecimal legacyCharged;
  /** Legacy rows refunded in the range, full amount. */
  private BigDecimal legacyRefunded;
  private long grantCount;
  /** {@code paid} or {@code created}. */
  private String dateBy;
}
