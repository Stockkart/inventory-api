package com.inventory.plan.service.receipt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.documentservice.api.PlanReceiptDocument;
import com.inventory.documentservice.api.PlanReceiptDocument.Line;
import com.inventory.documentservice.api.PlanReceiptDocument.Total;
import com.inventory.documentservice.api.PlanReceiptDocuments;
import com.inventory.plan.api.port.ShopPort;
import com.inventory.plan.api.port.ShopPort.ReceiptShop;
import com.inventory.plan.domain.model.OrderLine;
import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.model.PlanTransaction;
import com.inventory.plan.domain.repository.PlanPaymentOrderRepository;
import com.inventory.plan.domain.repository.PlanTransactionRepository;
import com.inventory.plan.utils.constants.PlanPaymentConstants;
import com.inventory.plan.validation.PlanValidator;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PlanReceiptServiceTest {

  private static final String SHOP = "shop-1";
  private static final String ORDER = "order-1";
  private static final String NUMBER = "SKR/2026-27/000123";
  private static final byte[] PDF = "%PDF-1.4 receipt".getBytes();
  /** 4 Dec 2026, 12:41 AM IST. */
  private static final Instant PAID_AT = Instant.parse("2026-12-03T19:11:00Z");
  private static final Instant TERM_END = Instant.parse("2027-12-02T00:00:00Z");

  @Mock private PlanPaymentOrderRepository orderRepository;
  @Mock private PlanTransactionRepository transactionRepository;
  @Mock private PlanValidator planValidator;
  @Mock private PlanReceiptNumberService receiptNumberService;
  @Mock private ShopPort shopPort;
  @Mock private PlanReceiptDocuments receiptDocuments;
  @Spy private PlanOrderGst orderGst = new PlanOrderGst(new BigDecimal("18"));

  @InjectMocks private PlanReceiptService service;

  @BeforeEach
  void setUp() {
    when(receiptNumberService.assignIfMissing(any())).thenReturn(NUMBER);
    when(shopPort.getReceiptShop(SHOP)).thenReturn(Optional.of(shop("Kuber Pharma")));
    when(receiptDocuments.pdf(any())).thenReturn(PDF);
    when(transactionRepository.findFirstByPaymentOrderId(ORDER)).thenReturn(Optional.empty());
  }

  private static ReceiptShop shop(String name) {
    return new ReceiptShop(name, "08ABCDE1234F1Z5", "9828606899");
  }

  /** The sample order of the approved mockup: two add-ons, wallet credit, stored GST split. */
  private static PlanPaymentOrder order(String status) {
    PlanPaymentOrder o = new PlanPaymentOrder();
    o.setId(ORDER);
    o.setShopId(SHOP);
    o.setStatus(status);
    o.setProvider(PlanPaymentConstants.PROVIDER_RAZORPAY);
    o.setPaymentMethod("upi");
    o.setProviderPaymentId("pay_U7gV7Kg06sM3k3");
    o.setPlanName("Professional");
    o.setAddOnOnly(true);
    o.setDurationMonths(12);
    o.setPaidAt(PAID_AT);
    o.setCreatedAt(PAID_AT.minusSeconds(60));
    o.setTermEndsAt(TERM_END);
    o.setSubtotal(new BigDecimal("15.00"));
    o.setDiscountTotal(new BigDecimal("2.50"));
    o.setWalletCredit(new BigDecimal("0.25"));
    o.setAmount(new BigDecimal("12.25"));
    o.setTaxableAmount(new BigDecimal("10.38"));
    o.setGstAmount(new BigDecimal("1.87"));
    o.setGstRatePercent(new BigDecimal("18"));
    o.setItems(List.of(
        line("EXTRA_USER", "Additional User", "5.00", "2.50", "2.50"),
        line("MARKETING", "Marketing Module", "10.00", "0", "10.00")));
    return o;
  }

  private static OrderLine line(String code, String name, String unit, String discount, String total) {
    return OrderLine.builder().type("ADDON").code(code).name(name).quantity(1)
        .unitPrice(new BigDecimal(unit)).discount(new BigDecimal(discount))
        .lineTotal(new BigDecimal(total)).build();
  }

  private void given(PlanPaymentOrder order) {
    when(orderRepository.findByIdAndShopId(ORDER, SHOP)).thenReturn(Optional.of(order));
  }

  private PlanReceiptDocument document(PlanPaymentOrder order) {
    return service.document(order, shop("Kuber Pharma"), NUMBER);
  }

  private static List<String> labels(PlanReceiptDocument document) {
    return document.totals().stream().map(Total::label).toList();
  }

  private static List<String> values(PlanReceiptDocument document) {
    return document.totals().stream().map(Total::value).toList();
  }

  @Test
  void notPaidOrderHasNoReceipt() {
    for (String status : List.of(PlanPaymentConstants.STATUS_CREATED,
        PlanPaymentConstants.STATUS_PAYMENT_PENDING, PlanPaymentConstants.STATUS_PAYMENT_FAILED,
        PlanPaymentConstants.STATUS_EXPIRED)) {
      given(order(status));

      assertThatThrownBy(() -> service.render(SHOP, ORDER))
          .as(status)
          .isInstanceOfSatisfying(BaseException.class,
              e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.RECEIPT_NOT_AVAILABLE));
    }
  }

  @Test
  void otherShopOrderIs404() {
    when(orderRepository.findByIdAndShopId(ORDER, "shop-2")).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.render("shop-2", ORDER)).isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void paidAndFulfilmentFailedOrdersGetReceiptWithoutValidTill() {
    for (String status : List.of(PlanPaymentConstants.STATUS_PAID, PlanPaymentConstants.STATUS_FULFILMENT_FAILED)) {
      PlanReceiptDocument document = document(order(status));

      assertThat(document.lines()).as(status).extracting(Line::sub)
          .allSatisfy(sub -> assertThat(sub).isEqualTo("Add-on"));
    }
  }

  @Test
  void fulfilledOrderMatchesTheMockup() {
    PlanReceiptDocument document = document(order(PlanPaymentConstants.STATUS_FULFILLED));

    assertThat(document.receiptNumber()).isEqualTo(NUMBER);
    assertThat(document.shopName()).isEqualTo("Kuber Pharma");
    assertThat(document.gstin()).isEqualTo("08ABCDE1234F1Z5");
    assertThat(document.phone()).isEqualTo("9828606899");
    assertThat(document.paidOn()).isEqualTo("4 Dec 2026, 12:41 AM");
    assertThat(document.method()).isEqualTo("UPI (Razorpay)");
    assertThat(document.transactionId()).isEqualTo("pay_U7gV7Kg06sM3k3");
    assertThat(document.lines()).hasSize(2);
    Line first = document.lines().get(0);
    assertThat(first.name()).isEqualTo("Additional User");
    assertThat(first.sub()).isEqualTo("Add-on · valid till 2 Dec 2027");
    assertThat(first.quantity()).isEqualTo("1");
    assertThat(first.price()).isEqualTo("₹5.00");
    assertThat(first.discount()).isEqualTo("−₹2.50");
    assertThat(first.amount()).isEqualTo("₹2.50");
    assertThat(document.lines().get(1).discount()).isEqualTo("—");
    assertThat(labels(document)).containsExactly(
        "Subtotal", "Discount", "Wallet credit", "Taxable value", "GST (18%)", "Total paid");
    assertThat(values(document)).containsExactly("₹15.00", "−₹2.50", "−₹0.25", "₹10.38", "₹1.87", "₹12.25");
    assertThat(document.totals().get(5).strong()).isTrue();
    assertThat(document.showGstNote()).isTrue();
    assertThat(document.refundedText()).isNull();
  }

  @Test
  void validTillComesFromTheGrantRecord() {
    PlanTransaction grant = new PlanTransaction();
    grant.setTermEndsAt(Instant.parse("2028-01-15T00:00:00Z"));
    when(transactionRepository.findFirstByPaymentOrderId(ORDER)).thenReturn(Optional.of(grant));

    PlanReceiptDocument document = document(order(PlanPaymentConstants.STATUS_FULFILLED));

    assertThat(document.lines().get(0).sub()).isEqualTo("Add-on · valid till 15 Jan 2028");
  }

  @Test
  void aRefundedOrderNoLongerShowsAValidTill() {
    PlanPaymentOrder order = order(PlanPaymentConstants.STATUS_REFUNDED);
    order.setRefundedAmount(new BigDecimal("12.25"));

    assertThat(document(order).lines()).extracting(Line::sub)
        .allSatisfy(sub -> assertThat(sub).isEqualTo("Add-on"));
  }

  @Test
  void aPlanLineShowsItsDuration() {
    PlanPaymentOrder order = order(PlanPaymentConstants.STATUS_FULFILLED);
    order.setAddOnOnly(false);
    order.setItems(List.of(OrderLine.builder().type("PLAN").code("PRO").name("Professional").quantity(1)
        .unitPrice(new BigDecimal("4999.00")).discount(BigDecimal.ZERO)
        .lineTotal(new BigDecimal("4999.00")).build()));

    assertThat(document(order).lines().get(0).sub()).isEqualTo("Plan · 12 months · valid till 2 Dec 2027");
  }

  @Test
  void partialRefundShowsRefundedRow() {
    PlanPaymentOrder order = order(PlanPaymentConstants.STATUS_FULFILLED);
    order.setRefundedAmount(new BigDecimal("2.50"));
    order.setRefundedAt(Instant.parse("2026-12-05T08:00:00Z"));

    assertThat(document(order).refundedText()).isEqualTo("Refunded ₹2.50 on 5 Dec 2026");
  }

  @Test
  void paymentMethodLabels() {
    assertThat(methodOf("razorpay", "netbanking")).isEqualTo("Net banking (Razorpay)");
    assertThat(methodOf("razorpay", "card")).isEqualTo("Card (Razorpay)");
    assertThat(methodOf("razorpay", "wallet")).isEqualTo("Wallet (Razorpay)");
    assertThat(methodOf("razorpay", "emi")).isEqualTo("EMI (Razorpay)");
    assertThat(methodOf("razorpay", "cardless_emi")).isEqualTo("Cardless EMI (Razorpay)");
    assertThat(methodOf("razorpay", "paylater")).isEqualTo("Pay later (Razorpay)");
    assertThat(methodOf("razorpay", "bank_transfer")).isEqualTo("Bank transfer (Razorpay)");
    assertThat(methodOf("razorpay", null)).isEqualTo("Razorpay");
    assertThat(methodOf("wallet", "WALLET")).isEqualTo("StockKart wallet");
  }

  private String methodOf(String provider, String method) {
    PlanPaymentOrder order = order(PlanPaymentConstants.STATUS_FULFILLED);
    order.setProvider(provider);
    order.setPaymentMethod(method);
    return document(order).method();
  }

  @Test
  void blankShopDetailsAreLeftOut() {
    PlanReceiptDocument document = service.document(order(PlanPaymentConstants.STATUS_FULFILLED),
        new ReceiptShop("Kuber Pharma", " ", null), NUMBER);

    assertThat(document.gstin()).isNull();
    assertThat(document.phone()).isNull();
    assertThat(document.shopName()).isEqualTo("Kuber Pharma");
  }

  @Test
  void anUnknownShopStillGetsAReceipt() {
    PlanReceiptDocument document = service.document(order(PlanPaymentConstants.STATUS_FULFILLED), null, NUMBER);

    assertThat(document.shopName()).isNull();
    assertThat(document.totals()).isNotEmpty();
  }

  @Test
  void walletOrderHasNoTransactionIdOrGst() {
    PlanPaymentOrder order = order(PlanPaymentConstants.STATUS_FULFILLED);
    order.setProvider(PlanPaymentConstants.PROVIDER_WALLET);
    order.setPaymentMethod(PlanPaymentConstants.PAYMENT_METHOD_WALLET);
    order.setProviderPaymentId(null);
    order.setAmount(BigDecimal.ZERO);
    order.setTaxableAmount(BigDecimal.ZERO);
    order.setGstAmount(BigDecimal.ZERO);

    PlanReceiptDocument document = document(order);

    assertThat(document.method()).isEqualTo("StockKart wallet");
    assertThat(document.transactionId()).isNull();
    assertThat(labels(document)).doesNotContain("Taxable value").noneMatch(l -> l.startsWith("GST"));
    assertThat(document.showGstNote()).isFalse();
  }

  @Test
  void anOrderWithMissingLineFieldsStillBuilds() {
    PlanPaymentOrder order = order(PlanPaymentConstants.STATUS_FULFILLED);
    order.setItems(List.of(OrderLine.builder().build()));
    order.setSubtotal(null);
    order.setDiscountTotal(null);
    order.setWalletCredit(null);
    order.setUpgradeCredit(null);

    PlanReceiptDocument document = document(order);

    assertThat(document.lines()).hasSize(1);
    assertThat(document.lines().get(0).discount()).isEqualTo("—");
    assertThat(labels(document)).doesNotContain("Subtotal", "Discount", "Wallet credit", "Upgrade credit");
  }

  @Test
  void anOrderWithoutItemsShowsOneLineForThePlan() {
    PlanPaymentOrder order = order(PlanPaymentConstants.STATUS_FULFILLED);
    order.setItems(null);

    PlanReceiptDocument document = document(order);

    assertThat(document.lines()).hasSize(1);
    assertThat(document.lines().get(0).name()).isEqualTo("Professional");
    assertThat(document.lines().get(0).amount()).isEqualTo("₹12.25");
  }

  @Test
  void renderHandsTheDocumentToTheRendererAndReturnsItsPdf() {
    given(order(PlanPaymentConstants.STATUS_FULFILLED));

    PlanReceipt receipt = service.render(SHOP, ORDER);

    ArgumentCaptor<PlanReceiptDocument> captor = ArgumentCaptor.forClass(PlanReceiptDocument.class);
    verify(receiptDocuments).pdf(captor.capture());
    assertThat(captor.getValue().receiptNumber()).isEqualTo(NUMBER);
    assertThat(captor.getValue().shopName()).isEqualTo("Kuber Pharma");
    assertThat(receipt.receiptNumber()).isEqualTo(NUMBER);
    assertThat(receipt.pdf()).isEqualTo(PDF);
  }

  @Test
  void downloadAssignsAMissingNumberFromTheCounter() {
    PlanPaymentOrder order = order(PlanPaymentConstants.STATUS_FULFILLED);
    given(order);

    service.render(SHOP, ORDER);

    verify(receiptNumberService).assignIfMissing(order);
  }

  @Test
  void extraStaffForMoreThanOneYearShowTheYears() {
    PlanPaymentOrder order = order(PlanPaymentConstants.STATUS_FULFILLED);
    OrderLine twoYears = line("HR_STAFF", "Extra staff", "150.00", "0", "300.00");
    twoYears.setYears(2);
    OrderLine oneYear = line("HR_STAFF", "Extra staff", "150.00", "0", "150.00");
    oneYear.setYears(1);
    order.setItems(List.of(twoYears, oneYear));

    assertThat(document(order).lines()).extracting(Line::quantity).containsExactly("1 x 2 years", "1");
  }
}
