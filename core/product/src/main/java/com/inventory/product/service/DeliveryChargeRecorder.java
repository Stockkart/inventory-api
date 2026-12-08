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
 * <p>A failed calculation is logged and writes nothing. A failed database write is NOT caught:
 * stock-in runs this inside its MongoDB transaction, where a failed write aborts the transaction,
 * so swallowing it would only move the failure to the next write and hide the cause (AGENTS.md
 * P8). The amend caller has no transaction and logs it there.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeliveryChargeRecorder {

  private final PurchaseTaxRecorder purchaseTaxRecorder;
  private final InventoryPricing inventoryPricing;

  /** Works the shares out from the invoice's lines and writes them (the invoice is not saved). */
  public void record(VendorPurchaseInvoice invoice) {
    Map<String, BigDecimal> byPricingId;
    try {
      byPricingId = sharesByPricingId(invoice);
    } catch (RuntimeException e) {
      log.error("Could not work out the delivery-charge shares of invoice {} (shop {}); "
              + "the lots keep the shares they had",
          invoice.getInvoiceNo(), invoice.getShopId(), e);
      return;
    }
    if (!byPricingId.isEmpty()) {
      inventoryPricing.setDeliveryCharges(byPricingId);
    }
  }

  private Map<String, BigDecimal> sharesByPricingId(VendorPurchaseInvoice invoice) {
    List<VendorPurchaseInvoiceLine> lines = invoice.getLines();
    if (lines == null || lines.isEmpty()) {
      return Map.of();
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
    return byPricingId;
  }
}
