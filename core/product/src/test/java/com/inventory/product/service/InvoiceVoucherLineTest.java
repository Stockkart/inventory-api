package com.inventory.product.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.inventory.documentservice.rest.dto.GenerateInvoiceRequest;
import com.inventory.product.domain.model.Purchase;
import com.inventory.product.domain.model.PurchaseItem;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class InvoiceVoucherLineTest {

  private static PurchaseItem line(String code, String before, String after) {
    PurchaseItem item = new PurchaseItem();
    item.setVoucherCode(code);
    item.setTotalBeforeVoucher(new BigDecimal(before));
    item.setTotalAmount(new BigDecimal(after));
    return item;
  }

  @Test
  void eachVoucherIsPrintedOnceWithWhatItTookOffAcrossItsLines() {
    Purchase bill = new Purchase();
    bill.setItems(List.of(
        line("TEA20", "105.00", "95.00"), line("TEA20", "210.00", "200.00"),
        line("CHAI5", "50.00", "45.00")));

    assertEquals(
        List.of(new GenerateInvoiceRequest.VoucherLine("TEA20", new BigDecimal("20.00")),
            new GenerateInvoiceRequest.VoucherLine("CHAI5", new BigDecimal("5.00"))),
        InvoiceService.voucherLines(bill));
  }
}
