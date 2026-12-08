package com.inventory.product.service;

import com.inventory.common.util.ChargeSpread;
import com.inventory.pricing.api.InventoryPricing;
import com.inventory.pricing.api.PricingView;
import com.inventory.product.domain.model.VendorPurchaseInvoice;
import com.inventory.product.domain.model.VendorPurchaseInvoiceLine;
import com.inventory.product.utils.PurchaseTaxBasis;
import com.inventory.product.utils.PurchaseTaxBasisResolver;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Saves each line's equal share of a supplier bill's delivery charge, with the GST on it, on the
 * line's pricing as {@code deliveryCharge}. A charge recorded only (paid by the shop, not on the
 * bill) is shared too: the shop paid it. Stored only; nothing reads it for a price.
 *
 * <p>Never fatal, like {@link PurchaseTaxRecorder#record}: stock already exists by the time this
 * runs, and a bill without its shares is recoverable.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeliveryChargeRecorder {

  private final PurchaseTaxRecorder purchaseTaxRecorder;
  private final InventoryPricing inventoryPricing;

  /** Works the shares out from the invoice's lines and writes them (the invoice is not saved). */
  public void record(VendorPurchaseInvoice invoice) {
    try {
      List<VendorPurchaseInvoiceLine> lines = invoice.getLines();
      if (lines == null || lines.isEmpty()) {
        return;
      }
      Map<String, PricingView> pricing = purchaseTaxRecorder.pricingByInventoryId(lines);
      PurchaseTaxBasis basis = PurchaseTaxBasisResolver.resolve(
          invoice, pricing::get, invoice.getTaxTreatment(), purchaseTaxRecorder.isInterstate(invoice));
      BigDecimal charge = invoice.getShippingCharge() == null
          ? BigDecimal.ZERO : invoice.getShippingCharge();
      BigDecimal total = charge.add(basis.chargesTax(PurchaseTaxBasis.ChargeKind.SHIPPING));
      // Equal weights make this an equal split; a zero share (no delivery charge) is stored as null.
      List<BigDecimal> shares =
          ChargeSpread.shares(total, Collections.nCopies(lines.size(), BigDecimal.ONE));

      Map<String, BigDecimal> byPricingId = new HashMap<>();
      for (int i = 0; i < lines.size(); i++) {
        PricingView lot = lines.get(i).getInventoryId() == null
            ? null : pricing.get(lines.get(i).getInventoryId());
        if (lot != null) {
          byPricingId.put(lot.id(), shares.get(i).signum() > 0 ? shares.get(i) : null);
        }
      }
      inventoryPricing.setDeliveryCharges(byPricingId);
    } catch (RuntimeException e) {
      log.error("Could not save the delivery-charge shares of invoice {} (shop {}); "
              + "the lots keep the shares they had",
          invoice.getInvoiceNo(), invoice.getShopId(), e);
    }
  }
}
