package com.inventory.documentservice.api.port;

import com.inventory.documentservice.api.InvoiceBrandingView;

/**
 * A shop's bill pictures for documents made outside the bill module (payslip-template T2): HR
 * has no access to the invoice settings, so the module that owns them implements this.
 */
public interface ShopPrintBranding {

  /**
   * The logo and signature as an A4 bill prints them now (same cache, and the same pause after an
   * image store failure, as bills).
   *
   * @return the pictures, or {@code null} when the shop prints none or they cannot be loaded now
   */
  InvoiceBrandingView a4(String shopId);

  /**
   * Whether the shop has a logo and a signature its A4 bills print, from the settings alone: the
   * image store is not asked.
   */
  Pictures pictures(String shopId);

  /**
   * @param logo a logo is uploaded and switched on for bills
   * @param signature a signature is uploaded and switched on for bills
   */
  record Pictures(boolean logo, boolean signature) {}
}
