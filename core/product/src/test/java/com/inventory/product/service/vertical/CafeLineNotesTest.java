package com.inventory.product.service.vertical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.ValidationException;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import com.inventory.product.rest.dto.request.CafeLineNoteRequest;
import com.inventory.product.service.PurchaseTargetedWriter;
import com.inventory.product.service.QuotationService;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CafeLineNotesTest {

  private final CafeTableBills bills = mock(CafeTableBills.class);
  private final PurchaseTargetedWriter writer = mock(PurchaseTargetedWriter.class);
  private final CafeLineNotes notes = new CafeLineNotes(bills, writer, mock(QuotationService.class));
  private final PurchaseItem mine = line(null, 2, 1);
  private final PurchaseItem guests = line("qr:o1:0", 1, 0);

  @BeforeEach
  void setUp() {
    Purchase bill = new Purchase();
    bill.setItems(List.of(guests, mine));
    when(bills.openBill("s1", "b1")).thenReturn(bill);
    when(writer.writeCart(eq("s1"), any(), any())).thenReturn(PurchaseTargetedWriter.CartWrite.WRITTEN);
  }

  @Test
  void theCountersOwnLineTakesTheNoteAndBlankTakesItOff() {
    notes.set("s1", "u1", "b1", request(null, " less sugar "));
    assertEquals("less sugar", mine.getNote());
    assertNull(guests.getNote(), "the guest's line of the same dish keeps its own");

    notes.set("s1", "u1", "b1", request(null, "  "));
    assertNull(mine.getNote());
  }

  @Test
  void aLineFullyWithTheKitchenIsRefused() {
    mine.setKotSentQuantity(2);

    assertThrows(ValidationException.class, () -> notes.set("s1", "u1", "b1", request(null, "no salt")));
    verify(writer, never()).writeCart(any(), any(), any());
  }

  @Test
  void anItemNoLongerOnTheBillIsRefused() {
    assertThrows(ValidationException.class, () -> notes.set("s1", "u1", "b1", request("gone", "no salt")));
  }

  private static CafeLineNoteRequest request(String lineRef, String note) {
    CafeLineNoteRequest r = new CafeLineNoteRequest();
    r.setLineRef(lineRef);
    r.setSellableRef("menu:tea");
    r.setNote(note);
    return r;
  }

  private static PurchaseItem line(String lineRef, int quantity, int sent) {
    PurchaseItem i = new PurchaseItem();
    i.setLineRef(lineRef);
    i.setSellableRef("menu:tea");
    i.setName("Tea");
    i.setBaseQuantity(quantity);
    i.setKotSentQuantity(sent);
    return i;
  }
}
