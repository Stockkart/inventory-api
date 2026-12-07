package com.inventory.accounting.service;

import static com.inventory.accounting.api.SystemAccountCode.BANK;
import static com.inventory.accounting.api.SystemAccountCode.CASH;
import static com.inventory.accounting.api.SystemAccountCode.DELIVERY_CHARGES_INCOME;
import static com.inventory.accounting.api.SystemAccountCode.SHIPPING_FREIGHT;
import static com.inventory.accounting.api.SystemAccountCode.SUNDRY_CREDITORS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.accounting.api.PostJournalLine;
import com.inventory.accounting.api.PostJournalRequest;
import com.inventory.accounting.api.SaleInvoicePostingRequest;
import com.inventory.accounting.api.VendorPurchaseInvoicePostingRequest;
import com.inventory.accounting.domain.model.JournalEntry;
import com.inventory.accounting.domain.repository.AccountRepository;
import com.inventory.accounting.domain.repository.JournalEntryRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * A charge recorded only is not owed to the vendor nor billed to the customer: on a purchase it
 * is the shop's expense against cash or bank, on a sale it is income collected in cash. The
 * entry still balances and the vendor payable / sale total are untouched by it.
 */
class AccountingFacadeOffInvoiceChargesTest {

  private AccountingPostingService posting;
  private AccountingFacadeImpl facade;

  @BeforeEach
  void setUp() {
    posting = mock(AccountingPostingService.class);
    JournalEntry stored = new JournalEntry();
    stored.setId("je-1");
    stored.setLines(List.of());
    when(posting.post(anyString(), anyString(), any(PostJournalRequest.class))).thenReturn(stored);
    facade = new AccountingFacadeImpl(posting, mock(JournalEntryRepository.class),
        mock(AccountRepository.class), mock(ChartOfAccountsSeeder.class));
  }

  private static BigDecimal bd(String v) {
    return new BigDecimal(v);
  }

  private PostJournalRequest posted() {
    ArgumentCaptor<PostJournalRequest> captor = ArgumentCaptor.forClass(PostJournalRequest.class);
    verify(posting).post(anyString(), anyString(), captor.capture());
    return captor.getValue();
  }

  private static BigDecimal sum(PostJournalRequest req, String account, boolean debit) {
    return req.lines().stream().filter(l -> account.equals(l.accountCode()))
        .map(l -> debit ? l.debit() : l.credit()).filter(v -> v != null)
        .reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  private static void assertBalanced(PostJournalRequest req) {
    BigDecimal dr = req.lines().stream().map(PostJournalLine::debit).filter(v -> v != null)
        .reduce(BigDecimal.ZERO, BigDecimal::add);
    BigDecimal cr = req.lines().stream().map(PostJournalLine::credit).filter(v -> v != null)
        .reduce(BigDecimal.ZERO, BigDecimal::add);
    assertThat(dr).isEqualByComparingTo(cr);
  }

  @Test
  void purchaseFreightRecordedOnlyIsAnExpenseAgainstBankNotTheVendor() {
    facade.postVendorPurchaseInvoice("shop-1", "user-1", VendorPurchaseInvoicePostingRequest.builder()
        .sourceId("vpi-1").txnDate(LocalDate.of(2026, 12, 7)).vendorId("v1").vendorDisplayName("KT")
        .goodsValue(bd("10000")).inputCgst(bd("900")).inputSgst(bd("900"))
        .shippingCharge(BigDecimal.ZERO).otherCharges(BigDecimal.ZERO)
        .invoiceTotal(bd("11800")).paidAmount(BigDecimal.ZERO).paymentMethod("CREDIT")
        .offInvoiceShipping(bd("500")).offInvoicePaidBy("ONLINE")
        .build());
    PostJournalRequest req = posted();
    assertThat(sum(req, SUNDRY_CREDITORS, false)).isEqualByComparingTo("11800.00");
    assertThat(sum(req, SHIPPING_FREIGHT, true)).isEqualByComparingTo("500.00");
    assertThat(sum(req, BANK, false)).isEqualByComparingTo("500.00");
    assertThat(sum(req, CASH, false)).isEqualByComparingTo("0");
    assertBalanced(req);
  }

  @Test
  void saleDeliveryRecordedOnlyIsCashIncomeOutsideTheBill() {
    facade.postSale("shop-1", "user-1", SaleInvoicePostingRequest.builder()
        .sourceId("sale-1").txnDate(LocalDate.of(2026, 12, 7))
        .taxableRevenue(bd("1000")).outputCgst(bd("90")).outputSgst(bd("90"))
        .saleTotal(bd("1180")).paidAmount(bd("1180")).paymentMethod("ONLINE")
        .offInvoiceDelivery(bd("50"))
        .build());
    PostJournalRequest req = posted();
    assertThat(sum(req, DELIVERY_CHARGES_INCOME, false)).isEqualByComparingTo("50.00");
    assertThat(sum(req, CASH, true)).isEqualByComparingTo("50.00");
    assertBalanced(req);
  }
}
