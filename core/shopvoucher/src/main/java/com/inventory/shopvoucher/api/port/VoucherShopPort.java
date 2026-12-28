package com.inventory.shopvoucher.api.port;

/** Which shops can have vouchers; core/product answers, since it knows the shop's vertical and QR. */
public interface VoucherShopPort {

  /** A cafe whose customers can order from a table QR: the only place a voucher is applied. */
  boolean sellsByQr(String shopId);
}
