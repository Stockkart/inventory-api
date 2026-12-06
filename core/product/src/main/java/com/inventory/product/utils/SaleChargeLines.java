package com.inventory.product.utils;

import com.inventory.product.api.SaleChargeGst;
import com.inventory.product.domain.model.PurchaseItem;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * A sale's lines as {@link SaleChargeGst} wants them: the taxable value each line's own GST was
 * worked on at checkout (the same basis as {@code calculateTax}), its combined rate and HSN.
 */
public final class SaleChargeLines {

  private SaleChargeLines() {}

  public static List<SaleChargeGst.SaleLine> of(List<PurchaseItem> items) {
    List<SaleChargeGst.SaleLine> out = new ArrayList<>();
    if (items == null) {
      return out;
    }
    for (PurchaseItem item : items) {
      if (item == null || item.getPriceToRetail() == null || item.getQuantity() == null) {
        continue;
      }
      BigDecimal taxable = CheckoutUtils
          .getTaxableLineValue(item, CheckoutUtils.getBillableQuantityAsDecimal(item))
          .setScale(2, RoundingMode.HALF_UP);
      out.add(new SaleChargeGst.SaleLine(taxable, CheckoutUtils.combinedGstRate(item), item.getHsn()));
    }
    return out;
  }
}
