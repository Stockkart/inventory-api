package com.inventory.product.utils;

import com.inventory.product.domain.model.BillVoucher;
import java.math.BigDecimal;
import java.math.RoundingMode;

/** How much a voucher takes off a bill's goods. */
public final class VoucherMaths {

  private VoucherMaths() {}

  /**
   * GST-inclusive rupees off {@code goods}: nothing below the minimum bill, a percentage up to the
   * voucher's maximum, and never so much that less than one rupee of {@code taxable} value is left.
   */
  public static BigDecimal discount(BillVoucher voucher, BigDecimal goods, BigDecimal taxable) {
    if (taxable.compareTo(BigDecimal.ONE) <= 0
        || (voucher.getMinimumBill() != null && goods.compareTo(voucher.getMinimumBill()) < 0)) {
      return BigDecimal.ZERO;
    }
    BigDecimal off = voucher.getValue();
    if (voucher.getType() == BillVoucher.Type.PERCENT) {
      off = goods.multiply(off).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
      if (voucher.getMaxDiscount() != null) {
        off = off.min(voucher.getMaxDiscount());
      }
    }
    BigDecimal most = goods.multiply(taxable.subtract(BigDecimal.ONE)).divide(taxable, 2, RoundingMode.DOWN);
    return off.min(most).max(BigDecimal.ZERO);
  }
}
