package com.inventory.plan.service.receipt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.documentservice.service.HtmlToPdfConverter;
import com.inventory.plan.domain.model.OrderLine;
import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.model.PlanTransaction;
import com.inventory.plan.domain.repository.PlanPaymentOrderRepository;
import com.inventory.plan.domain.repository.PlanTransactionRepository;
import com.inventory.plan.service.receipt.PlanReceiptView.Line;
import com.inventory.plan.service.receipt.PlanReceiptView.Total;
import com.inventory.plan.utils.constants.PlanPaymentConstants;
import com.inventory.plan.validation.PlanValidator;
import com.inventory.user.service.ShopServiceAdapter;
import com.inventory.user.service.ShopServiceAdapter.ShopSummary;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PlanReceiptServiceTest {

  private static final String SHOP = "shop-1";
  private static final String ORDER = "order-1";
  private static final String NUMBER = "SKR/2026-27/000123";
  /** 4 Dec 2026, 12:41 AM IST. */
  private static final Instant PAID_AT = Instant.parse("2026-12-03T19:11:00Z");
  private static final Instant TERM_END = Instant.parse("2027-12-02T00:00:00Z");

  @Mock private PlanPaymentOrderRepository orderRepository;
  @Mock private PlanTransactionRepository transactionRepository;
  @Mock private PlanValidator planValidator;
  @Mock private PlanReceiptNumberService receiptNumberService;
  @Mock private ShopServiceAdapter shopServiceAdapter;
  @Spy private PlanOrderGst orderGst = new PlanOrderGst(new BigDecimal("18"));
  @Spy private HtmlToPdfConverter pdfConverter = new HtmlToPdfConverter();
  @Spy private TemplateEngine templateEngine = engine();

  @InjectMocks private PlanReceiptService service;

  @BeforeEach
  void setUp() {
    when(receiptNumberService.assignIfMissing(any())).thenReturn(NUMBER);
    when(shopServiceAdapter.getShopSummary(SHOP)).thenReturn(shop("Kuber Pharma"));
    when(transactionRepository.findFirstByPaymentOrderId(ORDER)).thenReturn(Optional.empty());
  }

  private static TemplateEngine engine() {
    ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
    resolver.setPrefix("templates/");
    resolver.setSuffix(".html");
    resolver.setTemplateMode(TemplateMode.HTML);
    resolver.setCharacterEncoding("UTF-8");
    SpringTemplateEngine engine = new SpringTemplateEngine();
    engine.setTemplateResolver(resolver);
    return engine;
  }

  private static ShopSummary shop(String name) {
    ShopSummary shop = new ShopSummary(name);
    shop.setGstin("08ABCDE1234F1Z5");
    shop.setPhone("9828606899");
    return shop;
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
    o.setAmount(new BigDecimal("9.75"));
    o.setTaxableAmount(new BigDecimal("8.26"));
    o.setGstAmount(new BigDecimal("1.49"));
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

  private PlanReceiptView view(PlanPaymentOrder order) {
    return service.view(order, shop("Kuber Pharma"), NUMBER);
  }

  private static List<String> labels(PlanReceiptView view) {
    return view.totals().stream().map(Total::label).toList();
  }

  private static List<String> values(PlanReceiptView view) {
    return view.totals().stream().map(Total::value).toList();
  }

  private static String text(byte[] pdf) throws IOException {
    try (PDDocument doc = PDDocument.load(pdf)) {
      return new PDFTextStripper().getText(doc);
    }
  }

  private static int pages(byte[] pdf) throws IOException {
    try (PDDocument doc = PDDocument.load(pdf)) {
      return doc.getNumberOfPages();
    }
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
      PlanReceiptView view = view(order(status));

      assertThat(view.lines()).as(status).extracting(Line::sub)
          .allSatisfy(sub -> assertThat(sub).isEqualTo("Add-on"));
    }
  }

  @Test
  void fulfilledOrderViewMatchesMockup() {
    PlanReceiptView view = view(order(PlanPaymentConstants.STATUS_FULFILLED));

    assertThat(view.receiptNumber()).isEqualTo(NUMBER);
    assertThat(view.shopName()).isEqualTo("Kuber Pharma");
    assertThat(view.gstin()).isEqualTo("08ABCDE1234F1Z5");
    assertThat(view.phone()).isEqualTo("9828606899");
    assertThat(view.paidOn()).isEqualTo("4 Dec 2026, 12:41 AM");
    assertThat(view.method()).isEqualTo("UPI (Razorpay)");
    assertThat(view.transactionId()).isEqualTo("pay_U7gV7Kg06sM3k3");
    assertThat(view.lines()).hasSize(2);
    Line first = view.lines().get(0);
    assertThat(first.name()).isEqualTo("Additional User");
    assertThat(first.sub()).isEqualTo("Add-on · valid till 2 Dec 2027");
    assertThat(first.quantity()).isEqualTo("1");
    assertThat(first.price()).isEqualTo("₹5.00");
    assertThat(first.discount()).isEqualTo("−₹2.50");
    assertThat(first.amount()).isEqualTo("₹2.50");
    assertThat(view.lines().get(1).discount()).isEqualTo("—");
    assertThat(labels(view)).containsExactly(
        "Subtotal", "Discount", "Wallet credit", "Taxable value", "GST (18%)", "Total paid");
    assertThat(values(view)).containsExactly("₹15.00", "−₹2.50", "−₹0.25", "₹8.26", "₹1.49", "₹9.75");
    assertThat(view.totals().get(5).strong()).isTrue();
    assertThat(view.showGstNote()).isTrue();
    assertThat(view.refundedText()).isNull();
  }

  @Test
  void validTillComesFromTheGrantRecord() {
    PlanTransaction grant = new PlanTransaction();
    grant.setTermEndsAt(Instant.parse("2028-01-15T00:00:00Z"));
    when(transactionRepository.findFirstByPaymentOrderId(ORDER)).thenReturn(Optional.of(grant));

    PlanReceiptView view = service.view(order(PlanPaymentConstants.STATUS_FULFILLED), shop("Kuber Pharma"), NUMBER);

    assertThat(view.lines().get(0).sub()).isEqualTo("Add-on · valid till 15 Jan 2028");
  }

  @Test
  void aPlanLineShowsItsDuration() {
    PlanPaymentOrder order = order(PlanPaymentConstants.STATUS_FULFILLED);
    order.setAddOnOnly(false);
    order.setItems(List.of(OrderLine.builder().type("PLAN").code("PRO").name("Professional").quantity(1)
        .unitPrice(new BigDecimal("4999.00")).discount(BigDecimal.ZERO)
        .lineTotal(new BigDecimal("4999.00")).build()));

    assertThat(view(order).lines().get(0).sub()).isEqualTo("Plan · 12 months · valid till 2 Dec 2027");
  }

  @Test
  void partialRefundShowsRefundedRow() {
    PlanPaymentOrder order = order(PlanPaymentConstants.STATUS_FULFILLED);
    order.setRefundedAmount(new BigDecimal("2.50"));
    order.setRefundedAt(Instant.parse("2026-12-05T08:00:00Z"));

    assertThat(view(order).refundedText()).isEqualTo("Refunded ₹2.50 on 5 Dec 2026");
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
    return view(order).method();
  }

  @Test
  void omitsMissingShopDetails() throws IOException {
    ShopSummary bare = new ShopSummary("Kuber Pharma");
    PlanReceiptView view = service.view(order(PlanPaymentConstants.STATUS_FULFILLED), bare, NUMBER);

    assertThat(view.gstin()).isNull();
    assertThat(view.phone()).isNull();
    String html = service.html(view);
    assertThat(html).doesNotContain("GSTIN").doesNotContain("Phone").doesNotContain("null");
  }

  @Test
  void escapesShopAndItemText() {
    PlanPaymentOrder order = order(PlanPaymentConstants.STATUS_FULFILLED);
    order.setItems(List.of(line("X", "<script>alert(1)</script> & co", "5.00", "0", "5.00")));
    PlanReceiptView view = service.view(order, shop("Bad <b>Shop</b> & Sons"), NUMBER);

    String html = service.html(view);

    assertThat(html).contains("&lt;script&gt;alert(1)&lt;/script&gt; &amp; co");
    assertThat(html).contains("Bad &lt;b&gt;Shop&lt;/b&gt; &amp; Sons");
    assertThat(html).doesNotContain("<script>alert").doesNotContain("<b>Shop</b>");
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

    PlanReceiptView view = view(order);

    assertThat(view.method()).isEqualTo("StockKart wallet");
    assertThat(view.transactionId()).isNull();
    assertThat(labels(view)).doesNotContain("Taxable value").noneMatch(l -> l.startsWith("GST"));
    assertThat(view.showGstNote()).isFalse();
    assertThat(service.html(view)).doesNotContain("Transaction ID").doesNotContain("Amounts include GST");
  }

  @Test
  void rendersOrderWithMissingLineFields() throws IOException {
    PlanPaymentOrder order = order(PlanPaymentConstants.STATUS_FULFILLED);
    order.setItems(List.of(OrderLine.builder().build()));
    order.setSubtotal(null);
    order.setDiscountTotal(null);
    order.setWalletCredit(null);
    order.setUpgradeCredit(null);

    PlanReceiptView view = view(order);

    assertThat(view.lines()).hasSize(1);
    assertThat(view.lines().get(0).discount()).isEqualTo("—");
    assertThat(labels(view)).doesNotContain("Subtotal", "Discount", "Wallet credit", "Upgrade credit");
    assertThat(new String(service.pdf(view), 0, 4)).isEqualTo("%PDF");
  }

  @Test
  void anOrderWithoutItemsShowsOneLineForThePlan() {
    PlanPaymentOrder order = order(PlanPaymentConstants.STATUS_FULFILLED);
    order.setItems(null);

    PlanReceiptView view = view(order);

    assertThat(view.lines()).hasSize(1);
    assertThat(view.lines().get(0).name()).isEqualTo("Professional");
    assertThat(view.lines().get(0).amount()).isEqualTo("₹9.75");
  }

  @Test
  void longTextStaysOnOnePage() throws IOException {
    PlanPaymentOrder order = order(PlanPaymentConstants.STATUS_FULFILLED);
    order.setProviderPaymentId("pay_" + "A".repeat(120));
    PlanReceiptView view = service.view(order, shop("Kuber Pharma and Sons Wholesale Medicines ".repeat(5)), NUMBER);

    assertThat(pages(service.pdf(view))).isEqualTo(1);
  }

  @Test
  void renderReturnsPdfWithReceiptNumber() throws IOException {
    given(order(PlanPaymentConstants.STATUS_FULFILLED));

    PlanReceipt receipt = service.render(SHOP, ORDER);

    assertThat(receipt.receiptNumber()).isEqualTo(NUMBER);
    assertThat(new String(receipt.pdf(), 0, 4)).isEqualTo("%PDF");
    String text = text(receipt.pdf());
    assertThat(text).contains("PAYMENT RECEIPT").contains(NUMBER).contains("₹9.75")
        .contains("Kuber Pharma").contains("pay_U7gV7Kg06sM3k3").contains("It is not a tax invoice.");
    assertThat(text).doesNotContain(ORDER);
  }

  @Test
  void downloadAssignsAMissingNumberFromTheCounter() {
    PlanPaymentOrder order = order(PlanPaymentConstants.STATUS_FULFILLED);
    given(order);

    service.render(SHOP, ORDER);

    verify(receiptNumberService).assignIfMissing(order);
  }
}
