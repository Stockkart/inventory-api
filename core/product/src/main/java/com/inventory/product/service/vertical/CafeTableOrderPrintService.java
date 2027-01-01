package com.inventory.product.service.vertical;

import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.documentservice.api.PdfDocuments;
import com.inventory.product.domain.model.CafeTableOrder;
import com.inventory.product.domain.model.CafeTableOrderStatus;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.enums.PurchaseStatus;
import com.inventory.product.domain.repository.CafeTableOrderRepository;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.service.InvoiceService;
import com.inventory.product.service.InvoiceSettingsService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

/** What a sent table order puts on the counter's printer: its kitchen tickets, then its own bill. */
@Service
public class CafeTableOrderPrintService {

  private final CafeTableOrderRepository orders;
  private final PurchaseRepository purchases;
  private final CafeKotService kot;
  private final InvoiceService invoices;
  private final InvoiceSettingsService invoiceSettings;
  private final PdfDocuments pdfs;
  private final MongoTemplate mongoTemplate;

  public CafeTableOrderPrintService(
      CafeTableOrderRepository orders,
      PurchaseRepository purchases,
      CafeKotService kot,
      InvoiceService invoices,
      InvoiceSettingsService invoiceSettings,
      PdfDocuments pdfs,
      MongoTemplate mongoTemplate) {
    this.orders = orders;
    this.purchases = purchases;
    this.kot = kot;
    this.invoices = invoices;
    this.invoiceSettings = invoiceSettings;
    this.pdfs = pdfs;
    this.mongoTemplate = mongoTemplate;
  }

  /** {@link #parts} as one PDF, each page keeping its own length. */
  public byte[] print(String shopId, String orderId, boolean withBill, Boolean reprint) {
    List<byte[]> parts = parts(shopId, orderId, withBill, reprint);
    return parts.size() == 1 ? parts.get(0) : pdfs.join(parts);
  }

  /**
   * Each ticket and the bill as its own PDF, in print order. Tickets printed before are stamped REPRINT, so the kitchen does not cook them twice.
   *
   * @param withBill add the order's own bill, on the shop's receipt roll whatever its usual layout,
   *     once it is completed; a table's shared bill is never added
   * @param reprint true stamps REPRINT (an older screen may have done the first print), false does
   *     not (the caller knows the printer got nothing), null stamps what was handed out before
   */
  public List<byte[]> parts(String shopId, String orderId, boolean withBill, Boolean reprint) {
    CafeTableOrder order =
        orders.findByIdAndShopId(orderId, shopId)
            .orElseThrow(() -> new ResourceNotFoundException("Order", "id", orderId));
    if (order.getStatus() != CafeTableOrderStatus.SENT || order.getPurchaseId() == null) {
      throw new ValidationException("This order has not been sent to the kitchen yet");
    }
    Purchase bill =
        purchases.findById(order.getPurchaseId())
            .filter(p -> shopId.equals(p.getShopId()))
            .orElseThrow(() -> new ResourceNotFoundException("Purchase", "id", order.getPurchaseId()));
    List<byte[]> parts = new ArrayList<>();
    boolean stamp = reprint != null ? reprint : order.getKotPrintedAt() != null;
    for (String kotId : ticketsOf(shopId, order, bill)) {
      parts.add(
          !stamp
              ? kot.kotDocument(shopId, kotId)
              : kot.reprint(shopId, kotId, UUID.randomUUID().toString()));
    }
    if (withBill && order.getOwnBillId() != null && bill.getStatus() == PurchaseStatus.COMPLETED) {
      parts.add(
          invoices.generateInvoicePdf(
              bill.getId(), shopId, invoiceSettings.receiptRoll(shopId).name()));
    }
    if (parts.isEmpty()) {
      throw new ValidationException("There is no kitchen ticket for this order");
    }
    if (order.getKotPrintedAt() == null) {
      mongoTemplate.updateFirst(
          Query.query(Criteria.where("_id").is(order.getId())),
          new Update().set("kotPrintedAt", Instant.now()),
          CafeTableOrder.class);
    }
    return parts;
  }

  /** The tickets of this order's own press; a bill of its own holds nothing else anyway. */
  private List<String> ticketsOf(String shopId, CafeTableOrder order, Purchase bill) {
    List<String> pressed =
        bill.getCafeKotPunches() == null
            ? List.of()
            : bill.getCafeKotPunches().stream()
                .filter(p -> ("qr-" + order.getPunchId()).equals(p.getIdempotencyKey()) && p.getKotIds() != null)
                .flatMap(p -> p.getKotIds().stream())
                .toList();
    if (!pressed.isEmpty() || order.getOwnBillId() == null) {
      return pressed;
    }
    return kot.listKots(shopId, bill.getId()).stream().map(t -> t.getKotId()).toList();
  }
}
