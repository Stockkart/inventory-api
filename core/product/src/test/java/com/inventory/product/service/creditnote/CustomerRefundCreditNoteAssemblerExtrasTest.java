package com.inventory.product.service.creditnote;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.documentservice.rest.dto.GenerateCreditNoteRequest;
import com.inventory.product.domain.model.InvoiceSettingsDefaults;
import com.inventory.product.domain.model.Refund;
import com.inventory.product.domain.model.RefundItem;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.repository.InventoryRepository;
import com.inventory.product.domain.repository.PurchaseRepository;
import com.inventory.product.domain.repository.RefundRepository;
import com.inventory.user.service.CustomerService;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** A credit note for a returned dish prints the extras the dish was sold with. */
class CustomerRefundCreditNoteAssemblerExtrasTest {

  private static final String SHOP = "shop-1";

  private final RefundRepository refunds = mock(RefundRepository.class);

  private GenerateCreditNoteRequest note(RefundItem... lines) {
    Refund refund = new Refund();
    refund.setId("r-1");
    refund.setShopId(SHOP);
    refund.setRefundedItems(List.of(lines));
    when(refunds.findById("r-1")).thenReturn(Optional.of(refund));
    CustomerRefundCreditNoteAssembler assembler =
        new CustomerRefundCreditNoteAssembler(
            refunds,
            mock(PurchaseRepository.class),
            mock(InventoryRepository.class),
            mock(CustomerService.class),
            mock(CreditNoteRequestSupport.class));
    return assembler.assemble("r-1", SHOP, new Shop(), InvoiceSettingsDefaults.unsavedDefaults(SHOP));
  }

  private static RefundItem line(List<String> extras) {
    RefundItem line = new RefundItem();
    line.setSellableRef("menu:m1");
    line.setName("Pizza");
    line.setQuantity(1);
    line.setPriceToRetail(new BigDecimal("100"));
    line.setExtras(extras);
    return line;
  }

  @Test
  void savedRefundToCreditNoteItemExtras() {
    GenerateCreditNoteRequest request = note(line(List.of("Thin crust", "Paneer")));

    assertEquals(List.of("Thin crust", "Paneer"), request.getItems().get(0).getExtras());
  }

  @Test
  void aLineWithoutExtrasLeavesTheNoteLineUntouched() {
    assertNull(note(line(null)).getItems().get(0).getExtras());
  }
}
