package com.inventory.plan.service.receipt;

import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.utils.PlanGstUtils;
import java.math.BigDecimal;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The GST split shown for a paid order, shared by the payment result page and the receipt so the
 * two always agree. GST rows appear only when {@code plan.gst-rate-percent} is above 0 and the
 * order charged something.
 */
@Component
public class PlanOrderGst {

  /** The taxable value and GST inside what the order charged, at {@code ratePercent}. */
  public record Split(BigDecimal taxable, BigDecimal gst, BigDecimal ratePercent) {}

  private final BigDecimal gstRatePercent;

  /** {@code gstRatePercent}: GST rate inside plan prices; 0 or unset hides the split. */
  public PlanOrderGst(@Value("${plan.gst-rate-percent:18}") BigDecimal gstRatePercent) {
    this.gstRatePercent = gstRatePercent;
  }

  /**
   * The split stored on the order; an order from before it was stored is split at the configured
   * rate. Empty when GST is off, or when the order charged nothing (fully wallet-paid).
   */
  public Optional<Split> forOrder(PlanPaymentOrder order) {
    if (gstRatePercent == null || gstRatePercent.signum() <= 0) {
      return Optional.empty();
    }
    if (order.getAmount() == null || order.getAmount().signum() <= 0) {
      return Optional.empty();
    }
    if (order.getGstAmount() != null && order.getTaxableAmount() != null) {
      BigDecimal rate = order.getGstRatePercent() != null ? order.getGstRatePercent() : gstRatePercent;
      return Optional.of(new Split(order.getTaxableAmount(), order.getGstAmount(), rate));
    }
    PlanGstUtils.GstSplit split = PlanGstUtils.splitInclusive(order.getAmount(), gstRatePercent);
    return Optional.of(new Split(split.taxable(), split.gst(), gstRatePercent));
  }
}
