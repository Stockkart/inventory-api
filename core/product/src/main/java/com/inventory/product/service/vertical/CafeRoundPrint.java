package com.inventory.product.service.vertical;

import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.documentservice.api.PdfDocuments;
import com.inventory.pluginengine.kot.CafeKotTicket;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.service.InvoiceService;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * Send & pay on paper as one PDF (cafe-dine-in-ux I9): the round's kitchen tickets, then the paid
 * bill, one page after another, so the browser opens one document instead of downloading two.
 * Tickets print unstamped: this is their first print. The bill takes the shop's usual layout.
 */
@Service
public class CafeRoundPrint {

  private final PurchaseRepository purchases;
  private final CafeKotService kot;
  private final InvoiceService invoices;
  private final PdfDocuments pdfs;

  public CafeRoundPrint(
      PurchaseRepository purchases, CafeKotService kot, InvoiceService invoices, PdfDocuments pdfs) {
    this.purchases = purchases;
    this.kot = kot;
    this.invoices = invoices;
    this.pdfs = pdfs;
  }

  /**
   * @param kotIds tickets of this bill to print first; each must be the bill's own
   * @param withBill add the bill, once it is paid
   */
  public byte[] print(String shopId, String purchaseId, List<String> kotIds, boolean withBill) {
    CafeTableService.requireShop(shopId);
    Purchase bill =
        purchases
            .findById(purchaseId)
            .filter(p -> shopId.equals(p.getShopId()))
            .orElseThrow(() -> new ResourceNotFoundException("Purchase", "id", purchaseId));
    List<String> wanted = kotIds == null ? List.of() : kotIds.stream().filter(k -> k != null && !k.isBlank()).toList();
    if (!wanted.isEmpty()) {
      Set<String> own =
          kot.listKots(shopId, purchaseId).stream().map(CafeKotTicket::getKotId).collect(Collectors.toSet());
      if (!own.containsAll(wanted)) {
        throw new ValidationException("A kitchen ticket is not on this bill");
      }
    }
    List<byte[]> parts = new ArrayList<>();
    for (String kotId : wanted) {
      parts.add(kot.kotDocument(shopId, kotId));
    }
    if (withBill && bill.getStatus() == PurchaseStatus.COMPLETED) {
      parts.add(invoices.generateInvoicePdf(purchaseId, shopId, null));
    }
    if (parts.isEmpty()) {
      throw new ValidationException("Nothing to print for this bill");
    }
    return parts.size() == 1 ? parts.get(0) : pdfs.join(parts);
  }
}
