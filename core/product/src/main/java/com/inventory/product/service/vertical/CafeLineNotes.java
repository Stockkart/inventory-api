package com.inventory.product.service.vertical;

import com.inventory.common.exception.BaseException;
import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.ValidationException;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.rest.dto.request.CafeLineNoteRequest;
import com.inventory.product.rest.dto.response.AddToCartResponse;
import com.inventory.product.service.PurchaseTargetedWriter;
import com.inventory.product.service.QuotationService;
import java.time.Instant;
import java.util.List;
import org.bson.Document;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/** The kitchen note ("less sugar") on a line of an open cafe bill, as a guest types on the phone. */
@Service
public class CafeLineNotes {

  private final CafeTableBills bills;
  private final PurchaseTargetedWriter writer;
  private final QuotationService quotations;

  public CafeLineNotes(CafeTableBills bills, PurchaseTargetedWriter writer, QuotationService quotations) {
    this.bills = bills;
    this.writer = writer;
    this.quotations = quotations;
  }

  /** Refused once the whole line is with the kitchen: no ticket would carry the note any more. */
  public AddToCartResponse set(String shopId, String userId, String purchaseId, CafeLineNoteRequest request) {
    String note = CafeQrOrderService.cleanNote(request.getNote());
    PurchaseTargetedWriter.CartWrite written =
        PurchaseTargetedWriter.retrying(
            () -> {
              Purchase bill = bills.openBill(shopId, purchaseId);
              Document before = writer.snapshot(bill);
              PurchaseItem line = lineOf(bill, request);
              int sent = line.getKotSentQuantity() == null ? 0 : line.getKotSentQuantity();
              if (line.getBaseQuantity() == null || line.getBaseQuantity() <= sent) {
                throw new ValidationException(
                    line.getName() + " is already with the kitchen. Tell them, or add another one with the note.");
              }
              line.setNote(StringUtils.hasText(note) ? note : null);
              bill.setUpdatedAt(Instant.now());
              return writer.writeCart(shopId, bill, before);
            });
    if (written == PurchaseTargetedWriter.CartWrite.UNADDRESSABLE) {
      throw new BaseException(ErrorCode.BILL_NOT_OPEN, "The note could not be saved. Try again.");
    }
    return quotations.getQuotation(purchaseId, userId, shopId);
  }

  private static PurchaseItem lineOf(Purchase bill, CafeLineNoteRequest request) {
    List<PurchaseItem> items = bill.getItems() == null ? List.of() : bill.getItems();
    return items.stream()
        .filter(
            i ->
                StringUtils.hasText(request.getLineRef())
                    ? request.getLineRef().equals(i.getLineRef())
                    : i.getLineRef() == null
                        && i.getSellableRef() != null
                        && i.getSellableRef().equals(request.getSellableRef()))
        .findFirst()
        .orElseThrow(() -> new ValidationException("That item is no longer on the bill"));
  }
}
