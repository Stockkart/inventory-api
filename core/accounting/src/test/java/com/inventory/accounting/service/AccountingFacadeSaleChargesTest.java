package com.inventory.accounting.service;

import static com.inventory.accounting.api.SystemAccountCode.DELIVERY_CHARGES_INCOME;
import static com.inventory.accounting.api.SystemAccountCode.OTHER_CHARGES_INCOME;
import static com.inventory.accounting.api.SystemAccountCode.OUTPUT_CGST;
import static com.inventory.accounting.api.SystemAccountCode.OUTPUT_SGST;
import static com.inventory.accounting.api.SystemAccountCode.SALES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.inventory.accounting.api.PostJournalLine;
import com.inventory.accounting.api.PostJournalRequest;
import com.inventory.accounting.api.SaleInvoicePostingRequest;
import com.inventory.accounting.domain.model.JournalEntry;
import com.inventory.accounting.domain.repository.AccountRepository;
import com.inventory.accounting.domain.repository.JournalEntryRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * A sale with a delivery charge posts the charge as its own income, the GST on it under the output
 * heads with the goods' GST, and still balances to the grand total the customer paid.
 */
class AccountingFacadeSaleChargesTest {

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

  private Map<String, BigDecimal> creditsByAccount(PostJournalRequest req) {
    return req.lines().stream()
        .filter(l -> l.credit() != null && l.credit().signum() > 0)
        .collect(Collectors.toMap(PostJournalLine::accountCode, PostJournalLine::credit, BigDecimal::add));
  }

  @Test
  void specWorkedExample_chargeIsIncomeAndTheEntryBalances() {
    // ₹1,000 goods at 18 %, ₹50 delivery at the items' rates: CGST 94.50, SGST 94.50, paid ₹1,239.
    SaleInvoicePostingRequest in = SaleInvoicePostingRequest.builder()
        .sourceId("sale-1").invoiceNo("INV-1").txnDate(LocalDate.of(2026, 12, 6))
        .taxableRevenue(bd("1000.00"))
        .outputCgst(bd("94.50")).outputSgst(bd("94.50")).outputIgst(BigDecimal.ZERO)
        .saleTotal(bd("1239.00")).paidAmount(bd("1239.00")).paymentMethod("CASH")
        .cogsAmount(BigDecimal.ZERO).roundOff(BigDecimal.ZERO)
        .deliveryCharge(bd("50.00")).otherCharges(null)
        .build();

    facade.postSale("shop-1", "user-1", in);

    ArgumentCaptor<PostJournalRequest> captor = ArgumentCaptor.forClass(PostJournalRequest.class);
    org.mockito.Mockito.verify(posting).post(anyString(), anyString(), captor.capture());
    PostJournalRequest req = captor.getValue();
    Map<String, BigDecimal> credits = creditsByAccount(req);
    assertThat(credits.get(SALES)).isEqualByComparingTo("1000.00");
    assertThat(credits.get(DELIVERY_CHARGES_INCOME)).isEqualByComparingTo("50.00");
    assertThat(credits.get(OUTPUT_CGST)).isEqualByComparingTo("94.50");
    assertThat(credits.get(OUTPUT_SGST)).isEqualByComparingTo("94.50");
    assertThat(credits).doesNotContainKey(OTHER_CHARGES_INCOME);

    BigDecimal debits = req.lines().stream().map(l -> l.debit() == null ? BigDecimal.ZERO : l.debit())
        .reduce(BigDecimal.ZERO, BigDecimal::add);
    BigDecimal creditsTotal = req.lines().stream().map(l -> l.credit() == null ? BigDecimal.ZERO : l.credit())
        .reduce(BigDecimal.ZERO, BigDecimal::add);
    assertThat(debits).isEqualByComparingTo(creditsTotal);
    assertThat(debits).isEqualByComparingTo("1239.00");
  }

  @Test
  void aSaleWithoutChargesPostsAsBefore() {
    SaleInvoicePostingRequest in = SaleInvoicePostingRequest.builder()
        .sourceId("sale-2").txnDate(LocalDate.of(2026, 12, 6))
        .taxableRevenue(bd("1000.00"))
        .outputCgst(bd("90.00")).outputSgst(bd("90.00"))
        .saleTotal(bd("1180.00")).paidAmount(bd("1180.00")).paymentMethod("CASH")
        .build();
    facade.postSale("shop-1", "user-1", in);
    ArgumentCaptor<PostJournalRequest> captor = ArgumentCaptor.forClass(PostJournalRequest.class);
    org.mockito.Mockito.verify(posting).post(anyString(), anyString(), captor.capture());
    Map<String, BigDecimal> credits = creditsByAccount(captor.getValue());
    assertThat(credits).doesNotContainKeys(DELIVERY_CHARGES_INCOME, OTHER_CHARGES_INCOME);
    assertThat(credits.get(SALES)).isEqualByComparingTo("1000.00");
  }
}
