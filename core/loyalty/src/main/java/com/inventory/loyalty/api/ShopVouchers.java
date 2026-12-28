package com.inventory.loyalty.api;

import java.math.BigDecimal;
import java.util.List;

/** Shop vouchers, for the modules that bill and show offers. */
public interface ShopVouchers {

  record Terms(String code, boolean percent, BigDecimal value, BigDecimal maxDiscount,
      BigDecimal minimumBill) {}

  record Offer(String code, String offerText) {}

  /** The voucher's terms if it works now for this customer; otherwise says why not. */
  Terms terms(String shopId, String code, String phone);

  /** Counts one use for a bill being completed, checking again. Counting a bill twice counts once. */
  void redeem(String shopId, String code, String purchaseId, String phone);

  /** Offers running now that the owner chose to show customers. Empty without the module. */
  List<Offer> offers(String shopId);
}
