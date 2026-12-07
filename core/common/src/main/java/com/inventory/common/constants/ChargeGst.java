package com.inventory.common.constants;

import java.math.BigDecimal;
import java.util.Set;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * How GST was charged on one bill-level charge (shipping, or other charges).
 *
 * <p>Null where a bill or vendor holds one means {@link ChargeGstMode#NONE}, so bills recorded
 * before the choice existed keep their figures.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ChargeGst {

  /** The rates a fixed-rate charge may carry. */
  public static final Set<Integer> FIXED_RATES = Set.of(5, 12, 18, 28, 40);

  private ChargeGstMode mode;
  /** The rate in percent; only for {@link ChargeGstMode#FIXED}. */
  private BigDecimal ratePct;

  public static ChargeGst none() {
    return new ChargeGst(ChargeGstMode.NONE, null);
  }

  public static ChargeGst itemRates() {
    return new ChargeGst(ChargeGstMode.ITEM_RATES, null);
  }

  public static ChargeGst fixed(int ratePct) {
    return new ChargeGst(ChargeGstMode.FIXED, BigDecimal.valueOf(ratePct));
  }

  public static ChargeGst offInvoice() {
    return new ChargeGst(ChargeGstMode.OFF_INVOICE, null);
  }

  /** Whether a charge with this choice is part of the invoice total (null = yes, as before). */
  public static boolean onInvoice(ChargeGst gst) {
    return modeOf(gst) != ChargeGstMode.OFF_INVOICE;
  }

  /** The amount of a charge that is on the invoice: the amount itself, or zero when recorded only. */
  public static BigDecimal onInvoiceAmount(BigDecimal amount, ChargeGst gst) {
    if (amount == null) {
      return BigDecimal.ZERO;
    }
    return onInvoice(gst) ? amount : BigDecimal.ZERO;
  }

  /** The amount of a charge that is recorded only: zero unless the choice is OFF_INVOICE. */
  public static BigDecimal offInvoiceAmount(BigDecimal amount, ChargeGst gst) {
    if (amount == null || onInvoice(gst)) {
      return BigDecimal.ZERO;
    }
    return amount;
  }

  /** The mode, reading a missing choice as {@link ChargeGstMode#NONE}. */
  public static ChargeGstMode modeOf(ChargeGst gst) {
    return gst == null || gst.getMode() == null ? ChargeGstMode.NONE : gst.getMode();
  }

  /** True when the rate is one a fixed-rate charge may carry. */
  public static boolean isFixedRate(BigDecimal ratePct) {
    if (ratePct == null || ratePct.signum() <= 0) {
      return false;
    }
    try {
      return FIXED_RATES.contains(ratePct.stripTrailingZeros().intValueExact());
    } catch (ArithmeticException notWhole) {
      return false;
    }
  }
}
