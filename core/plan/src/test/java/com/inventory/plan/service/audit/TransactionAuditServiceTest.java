package com.inventory.plan.service.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.ValidationException;
import com.inventory.plan.api.port.ShopPort;
import com.inventory.plan.api.port.ShopPort.ReferralShop;
import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.model.PlanTransaction;
import com.inventory.plan.domain.model.RefundSource;
import com.inventory.plan.domain.model.TermsAcceptance;
import com.inventory.plan.domain.repository.PlanPaymentOrderRepository;
import com.inventory.plan.domain.repository.PlanTransactionRepository;
import com.inventory.plan.rest.dto.response.AuditTransactionRow;
import com.inventory.plan.rest.dto.response.AuditTransactionTotals;
import com.inventory.plan.rest.dto.response.AuditTransactionsPageResponse;
import com.inventory.plan.rest.dto.response.PlanMisResponse;
import com.inventory.plan.service.mis.PlanMisService;
import com.inventory.plan.utils.PlanOrderMoney;
import com.inventory.plan.utils.constants.PlanConstants;
import com.inventory.plan.utils.constants.PlanPaymentConstants;
import com.inventory.plan.validation.AuditQueryValidator;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TransactionAuditServiceTest {

  /** 2026-12-07 15:30 IST. */
  private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");
  private static final LocalDate FROM = LocalDate.parse("2026-11-01");
  private static final LocalDate TO = LocalDate.parse("2026-11-30");
  /** 1 Nov 00:00 IST and 1 Dec 00:00 IST. */
  private static final Instant START = Instant.parse("2026-10-31T18:30:00Z");
  private static final Instant END = Instant.parse("2026-11-30T18:30:00Z");
  private static final BigDecimal RATE = new BigDecimal("18");

  @Mock private PlanPaymentOrderRepository orderRepository;
  @Mock private PlanTransactionRepository transactionRepository;
  @Mock private ShopPort shopPort;

  @Spy private AuditQueryValidator validator = new AuditQueryValidator();

  @InjectMocks private TransactionAuditService service;

  private final List<PlanPaymentOrder> orders = new ArrayList<>();
  private final List<PlanTransaction> transactions = new ArrayList<>();

  @BeforeEach
  void setUp() {
    service.clock = Clock.fixed(NOW, ZoneOffset.UTC);
    service.gstRatePercent = RATE;
    when(orderRepository.findAuditByPaidAt(any(), any()))
        .thenAnswer(i -> ordersIn(PlanPaymentOrder::getPaidAt, i.getArgument(0), i.getArgument(1)));
    when(orderRepository.findAuditByRefundedAt(any(), any()))
        .thenAnswer(i -> ordersIn(PlanPaymentOrder::getRefundedAt, i.getArgument(0), i.getArgument(1)));
    when(orderRepository.findAuditByCreatedAt(any(), any()))
        .thenAnswer(i -> ordersIn(PlanPaymentOrder::getCreatedAt, i.getArgument(0), i.getArgument(1)));
    when(orderRepository.findByShopId(anyString()))
        .thenAnswer(i -> orders.stream().filter(o -> i.getArgument(0).equals(o.getShopId())).toList());
    when(transactionRepository.findByCreatedAtInRange(any(), any()))
        .thenAnswer(i -> txIn(PlanTransaction::getCreatedAt, i.getArgument(0), i.getArgument(1)));
    when(transactionRepository.findByRefundedAtInRange(any(), any()))
        .thenAnswer(i -> txIn(PlanTransaction::getRefundedAt, i.getArgument(0), i.getArgument(1)));
    when(transactionRepository.findByShopIdIn(anyCollection())).thenAnswer(i -> {
      Collection<String> ids = i.getArgument(0);
      return transactions.stream().filter(t -> ids.contains(t.getShopId())).toList();
    });
    when(shopPort.referralShops(anyCollection())).thenAnswer(i -> {
      Collection<String> ids = i.getArgument(0);
      return ids.stream().map(id -> new ReferralShop(id, "Shop " + id, null, null, null)).toList();
    });
  }

  private List<PlanPaymentOrder> ordersIn(Function<PlanPaymentOrder, Instant> date, Instant from, Instant to) {
    return orders.stream().filter(o -> inRange(date.apply(o), from, to)).toList();
  }

  private List<PlanTransaction> txIn(Function<PlanTransaction, Instant> date, Instant from, Instant to) {
    return transactions.stream().filter(t -> inRange(date.apply(t), from, to)).toList();
  }

  private static boolean inRange(Instant at, Instant from, Instant to) {
    return at != null && !at.isBefore(from) && at.isBefore(to);
  }

  // ---- fixture -------------------------------------------------------------------------------

  private PlanPaymentOrder order(String id, String status, String amount, String createdAt, String paidAt) {
    PlanPaymentOrder o = new PlanPaymentOrder();
    o.setId(id);
    o.setShopId("s1");
    o.setStatus(status);
    o.setAmount(new BigDecimal(amount));
    o.setWalletCredit(BigDecimal.ZERO);
    o.setDiscountTotal(BigDecimal.ZERO);
    o.setCreatedAt(Instant.parse(createdAt));
    o.setPaidAt(paidAt == null ? null : Instant.parse(paidAt));
    o.setPlanName("Pro");
    BigDecimal taxable = new BigDecimal(amount).multiply(BigDecimal.valueOf(100))
        .divide(BigDecimal.valueOf(118), 2, RoundingMode.HALF_UP);
    o.setTaxableAmount(taxable);
    o.setGstAmount(new BigDecimal(amount).subtract(taxable));
    o.setGstRatePercent(RATE);
    orders.add(o);
    return o;
  }

  private static void refund(PlanPaymentOrder o, String at, RefundSource source, String amount) {
    o.setRefundedAt(Instant.parse(at));
    o.setRefundSource(source);
    o.setRefundedAmount(amount == null ? null : new BigDecimal(amount));
  }

  /** Paid in range, nothing refunded, stored GST, a discount and wallet credit. */
  private PlanPaymentOrder paidInRange() {
    PlanPaymentOrder a = order("a", PlanPaymentConstants.STATUS_FULFILLED, "1180", "2026-11-02T05:00:00Z",
        "2026-11-02T05:05:00Z");
    a.setDiscountTotal(new BigDecimal("100"));
    a.setWalletCredit(new BigDecimal("50"));
    a.setReceiptNumber("SKR/26-27/0001");
    a.setProviderOrderId("order_A1");
    return a;
  }

  /** Paid in October, refunded in full in November. */
  private PlanPaymentOrder paidBeforeRefundedInRange() {
    PlanPaymentOrder b = order("b", PlanPaymentConstants.STATUS_REFUNDED, "590", "2026-10-20T05:00:00Z",
        "2026-10-20T05:05:00Z");
    refund(b, "2026-11-05T05:00:00Z", RefundSource.GATEWAY_REFUND, "590");
    return b;
  }

  /** Paid in November, refunded in December. */
  private PlanPaymentOrder paidInRangeRefundedAfter() {
    PlanPaymentOrder c = order("c", PlanPaymentConstants.STATUS_REFUNDED, "1770", "2026-11-10T05:00:00Z",
        "2026-11-10T05:05:00Z");
    refund(c, "2026-12-03T05:00:00Z", RefundSource.GATEWAY_REFUND, "1770");
    return c;
  }

  /** Paid and admin-refunded in range; refundedAmount never stored. */
  private PlanPaymentOrder adminRefundedWithoutAmount() {
    PlanPaymentOrder d = order("d", PlanPaymentConstants.STATUS_REFUNDED, "2360", "2026-11-12T05:00:00Z",
        "2026-11-12T05:05:00Z");
    refund(d, "2026-11-20T05:00:00Z", RefundSource.ADMIN, null);
    return d;
  }

  /** Paid in range before orders stored their GST split. */
  private PlanPaymentOrder olderWithoutStoredGst() {
    PlanPaymentOrder e = order("e", PlanPaymentConstants.STATUS_FULFILLED, "1180", "2026-11-15T05:00:00Z",
        "2026-11-15T05:05:00Z");
    e.setTaxableAmount(null);
    e.setGstAmount(null);
    e.setGstRatePercent(null);
    return e;
  }

  /** Created in range, never paid. */
  private PlanPaymentOrder expiredAttempt() {
    PlanPaymentOrder f = order("f", PlanPaymentConstants.STATUS_EXPIRED, "1180", "2026-11-16T05:00:00Z", null);
    f.setFailureReason("Not paid in time");
    return f;
  }

  /** Paid in range, partly refunded in range; status stays FULFILLED. */
  private PlanPaymentOrder partlyRefunded() {
    PlanPaymentOrder g = order("g", PlanPaymentConstants.STATUS_FULFILLED, "1180", "2026-11-18T05:00:00Z",
        "2026-11-18T05:05:00Z");
    refund(g, "2026-11-25T05:00:00Z", RefundSource.GATEWAY_REFUND, "100");
    return g;
  }

  private void allOrders() {
    paidInRange();
    paidBeforeRefundedInRange();
    paidInRangeRefundedAfter();
    adminRefundedWithoutAmount();
    olderWithoutStoredGst();
    expiredAttempt();
    partlyRefunded();
  }

  private PlanTransaction tx(String id, String paymentMethod, String amount, String createdAt, String refundedAt) {
    PlanTransaction t = new PlanTransaction();
    t.setId(id);
    t.setShopId("s1");
    t.setPlanName("Legacy Pro");
    t.setPaymentMethod(paymentMethod);
    t.setAmount(new BigDecimal(amount));
    t.setCreatedAt(Instant.parse(createdAt));
    t.setRefundedAt(refundedAt == null ? null : Instant.parse(refundedAt));
    transactions.add(t);
    return t;
  }

  private AuditTransactionsPageResponse list(String dateBy, String status, Boolean refunded, String kind) {
    return service.list(dateBy, FROM, TO, status, refunded, null, kind, null, 0, 100);
  }

  private static List<String> ids(AuditTransactionsPageResponse page) {
    return page.getEntries().stream()
        .map(r -> r.getOrderId() != null ? r.getOrderId() : r.getTransactionId()).toList();
  }

  private static AuditTransactionRow row(AuditTransactionsPageResponse page, String id) {
    return page.getEntries().stream()
        .filter(r -> id.equals(r.getOrderId()) || id.equals(r.getTransactionId())).findFirst().orElseThrow();
  }

  private static BigDecimal money(String value) {
    return new BigDecimal(value);
  }

  // ---- totals --------------------------------------------------------------------------------

  @Test
  void totalsEqualMisForTheSameRange() {
    allOrders();
    tx("legacy-1", "UPI", "500", "2026-11-03T05:00:00Z", null);

    AuditTransactionTotals totals = list(null, null, null, null).getTotals();

    // The selection PlanMisService.report makes for the same range.
    List<PlanPaymentOrder> misSold = orders.stream()
        .filter(o -> PlanOrderMoney.SOLD_STATUSES.contains(o.getStatus()) && inRange(o.getPaidAt(), START, END))
        .toList();
    List<PlanPaymentOrder> misRefunded = orders.stream().filter(o -> inRange(o.getRefundedAt(), START, END)).toList();
    PlanMisResponse.Revenue mis = PlanMisService.revenue(misSold, misRefunded, RATE);

    assertThat(misSold).extracting(PlanPaymentOrder::getId).containsExactlyInAnyOrder("a", "c", "d", "e", "g");
    assertThat(misRefunded).extracting(PlanPaymentOrder::getId).containsExactlyInAnyOrder("b", "d", "g");
    assertThat(totals.getCount()).isEqualTo(mis.getPaidOrders());
    assertThat(totals.getCharged()).isEqualByComparingTo(mis.getGrossRevenue());
    assertThat(totals.getTaxable()).isEqualByComparingTo(mis.getGrossTaxable());
    assertThat(totals.getGst()).isEqualByComparingTo(mis.getGrossGst());
    assertThat(totals.getRefunded()).isEqualByComparingTo(mis.getRefundedAmount());
    assertThat(totals.getNet()).isEqualByComparingTo(mis.getNetRevenue());
    assertThat(totals.getWalletUsed()).isEqualByComparingTo(mis.getWalletCreditApplied());
    assertThat(totals.getDiscounts()).isEqualByComparingTo(mis.getDiscounts());
    // Hand-checked: 1180 + 1770 + 2360 + 1180 + 1180 charged; 590 + 2360 (admin, no amount) + 100 refunded.
    assertThat(totals.getCharged()).isEqualByComparingTo("7670");
    assertThat(totals.getRefunded()).isEqualByComparingTo("3050");
    assertThat(totals.getNet()).isEqualByComparingTo("4620");
    assertThat(totals.getGstEstimatedRows()).isEqualTo(1);
    assertThat(totals.getLegacyCharged()).isEqualByComparingTo("500");
    assertThat(totals.getDateBy()).isEqualTo("paid");
  }

  @Test
  void paidBeforeRangeRefundedInRangeShowsButOnlyCountsAsRefund() {
    paidBeforeRefundedInRange();

    AuditTransactionsPageResponse page = list("paid", null, null, null);

    assertThat(ids(page)).containsExactly("b");
    AuditTransactionTotals totals = page.getTotals();
    assertThat(totals.getCount()).isZero();
    assertThat(totals.getCharged()).isEqualByComparingTo("0");
    assertThat(totals.getRefunded()).isEqualByComparingTo("590");
    assertThat(totals.getNet()).isEqualByComparingTo("-590");
    AuditTransactionRow b = row(page, "b");
    assertThat(b.getRefundedAmount()).isEqualByComparingTo("590");
    assertThat(b.getNetAmount()).isEqualByComparingTo("0");
  }

  @Test
  void paidInRangeRefundedAfterCountsChargedNotRefunded() {
    paidInRangeRefundedAfter();

    AuditTransactionsPageResponse page = list("paid", null, null, null);

    assertThat(ids(page)).containsExactly("c");
    AuditTransactionTotals totals = page.getTotals();
    assertThat(totals.getCount()).isEqualTo(1);
    assertThat(totals.getCharged()).isEqualByComparingTo("1770");
    assertThat(totals.getRefunded()).isEqualByComparingTo("0");
    assertThat(totals.getNet()).isEqualByComparingTo("1770");
  }

  @Test
  void rowShowsWhenTheShopAgreedToTheNoRefundTermsAndNoneForOlderOrders() {
    PlanPaymentOrder agreed = paidInRange();
    agreed.setTermsAcceptance(TermsAcceptance.builder()
        .acceptedAt(Instant.parse("2026-11-02T04:59:00Z")).termsVersion("2026-12-08").build());
    PlanPaymentOrder before = olderWithoutStoredGst();

    AuditTransactionsPageResponse page = list(null, null, null, null);

    assertThat(row(page, "a").getTermsAcceptedAt()).isEqualTo(Instant.parse("2026-11-02T04:59:00Z"));
    assertThat(row(page, "a").getTermsVersion()).isEqualTo("2026-12-08");
    assertThat(row(page, before.getId()).getTermsAcceptedAt()).isNull();
    assertThat(row(page, before.getId()).getTermsVersion()).isNull();
  }

  @Test
  void adminRefundWithoutAmountGivesNetZero() {
    adminRefundedWithoutAmount();

    AuditTransactionRow d = row(list("paid", null, null, null), "d");

    assertThat(d.getRefundedAmount()).isEqualByComparingTo("2360");
    assertThat(d.getNetAmount()).isEqualByComparingTo("0");
    assertThat(d.getRefundSource()).isEqualTo(RefundSource.ADMIN);
  }

  @Test
  void unrefundedRowHasZeroRefundAndFullNet() {
    paidInRange();

    AuditTransactionRow a = row(list("paid", null, null, null), "a");

    assertThat(a.getRefundedAmount()).isEqualByComparingTo("0");
    assertThat(a.getNetAmount()).isEqualByComparingTo("1180");
    assertThat(a.getTaxableAmount()).isEqualByComparingTo("1000");
    assertThat(a.getGstAmount()).isEqualByComparingTo("180");
    assertThat(a.getGstEstimated()).isFalse();
    assertThat(a.getKind()).isEqualTo(AuditKind.PLAN);
    assertThat(a.getShopName()).isEqualTo("Shop s1");
  }

  @Test
  void legacyRowsHaveOwnTotals() {
    paidInRange();
    tx("legacy-1", "UPI", "500", "2026-11-03T05:00:00Z", null);
    tx("legacy-2", "UPI", "300", "2026-11-04T05:00:00Z", "2026-11-06T05:00:00Z");
    tx("legacy-old", "UPI", "200", "2026-09-04T05:00:00Z", "2026-11-07T05:00:00Z");
    PlanTransaction linked = tx("linked", "UPI", "1180", "2026-11-02T05:06:00Z", null);
    linked.setPaymentOrderId("a");

    AuditTransactionsPageResponse page = list("paid", null, null, null);

    assertThat(ids(page)).containsExactlyInAnyOrder("a", "legacy-1", "legacy-2");
    AuditTransactionTotals totals = page.getTotals();
    assertThat(totals.getLegacyCharged()).isEqualByComparingTo("500");
    assertThat(totals.getLegacyRefunded()).isEqualByComparingTo("500");
    assertThat(totals.getCharged()).isEqualByComparingTo("1180");
    assertThat(totals.getCount()).isEqualTo(1);
    assertThat(totals.getNet()).isEqualByComparingTo("1180");
    AuditTransactionRow legacy = row(page, "legacy-1");
    assertThat(legacy.getKind()).isEqualTo(AuditKind.LEGACY);
    assertThat(legacy.getOrderId()).isNull();
    assertThat(legacy.getAmount()).isEqualByComparingTo("500");
    assertThat(legacy.getTaxableAmount()).isEqualByComparingTo("423.73");
    assertThat(legacy.getGstAmount()).isEqualByComparingTo("76.27");
    assertThat(legacy.getGstEstimated()).isTrue();
    assertThat(legacy.getRefundedAmount()).isEqualByComparingTo("0");
    AuditTransactionRow refundedLegacy = row(page, "legacy-2");
    assertThat(refundedLegacy.getRefundedAmount()).isEqualByComparingTo("300");
    assertThat(refundedLegacy.getNetAmount()).isEqualByComparingTo("0");
  }

  @Test
  void grantRowsHaveNoMoney() {
    tx("grant-1", PlanConstants.ADMIN_GRANT_PAYMENT_METHOD, "0", "2026-11-03T05:00:00Z", null);
    tx("grant-2", PlanConstants.ADMIN_GRANT_PAYMENT_METHOD, "500", "2026-11-04T05:00:00Z", null);

    AuditTransactionsPageResponse page = list("paid", null, null, null);

    AuditTransactionRow grant = row(page, "grant-2");
    assertThat(grant.getKind()).isEqualTo(AuditKind.GRANT);
    assertThat(grant.getAmount()).isNull();
    assertThat(grant.getTaxableAmount()).isNull();
    assertThat(grant.getGstAmount()).isNull();
    assertThat(grant.getGstEstimated()).isNull();
    assertThat(grant.getRefundedAmount()).isNull();
    assertThat(grant.getNetAmount()).isNull();
    assertThat(grant.getPlanName()).isEqualTo("Legacy Pro");
    AuditTransactionTotals totals = page.getTotals();
    assertThat(totals.getGrantCount()).isEqualTo(2);
    assertThat(totals.getLegacyCharged()).isEqualByComparingTo("0");
    assertThat(totals.getCharged()).isEqualByComparingTo("0");
  }

  // ---- filters -------------------------------------------------------------------------------

  @Test
  void statusRefundedMatchesStoredStatusOnly() {
    allOrders();

    AuditTransactionsPageResponse page = list("paid", "refunded", null, null);

    assertThat(ids(page)).containsExactlyInAnyOrder("b", "c", "d");
    assertThat(page.getTotals().getCount()).isEqualTo(2);
    assertThat(page.getTotals().getCharged()).isEqualByComparingTo("4130");
    assertThat(page.getTotals().getRefunded()).isEqualByComparingTo("2950");
  }

  @Test
  void refundedTrueMatchesAnyRefundedAt() {
    allOrders();

    AuditTransactionsPageResponse page = list("paid", null, true, null);

    assertThat(ids(page)).containsExactlyInAnyOrder("b", "c", "d", "g");
    assertThat(page.getTotals().getRefunded()).isEqualByComparingTo("3050");
  }

  @Test
  void refundedFalseKeepsOnlyUnrefundedRows() {
    allOrders();

    assertThat(ids(list("paid", null, false, null))).containsExactlyInAnyOrder("a", "e");
  }

  @Test
  void kindFilterAppliesToRowsAndTotals() {
    paidInRange();
    PlanPaymentOrder addOn = olderWithoutStoredGst();
    addOn.setAddOnOnly(true);
    tx("legacy-1", "UPI", "500", "2026-11-03T05:00:00Z", null);

    AuditTransactionsPageResponse page = list("paid", null, null, "add_on_only");

    assertThat(ids(page)).containsExactly("e");
    assertThat(page.getTotals().getCharged()).isEqualByComparingTo("1180");
    assertThat(page.getTotals().getLegacyCharged()).isEqualByComparingTo("0");
  }

  @Test
  void queryMatchesReceiptAndGatewayIds() {
    paidInRange();
    olderWithoutStoredGst();

    AuditTransactionsPageResponse byReceipt =
        service.list(null, FROM, TO, null, null, null, null, "0001", 0, 25);
    AuditTransactionsPageResponse byGatewayId =
        service.list(null, FROM, TO, null, null, null, null, "ORDER_a1", 0, 25);

    assertThat(ids(byReceipt)).containsExactly("a");
    assertThat(ids(byGatewayId)).containsExactly("a");
    assertThat(byReceipt.getTotals().getCount()).isEqualTo(1);
  }

  @Test
  void olderOrderGstIsEstimated() {
    olderWithoutStoredGst();

    AuditTransactionsPageResponse page = list("paid", null, null, null);

    AuditTransactionRow e = row(page, "e");
    assertThat(e.getGstEstimated()).isTrue();
    assertThat(e.getTaxableAmount()).isEqualByComparingTo("1000.00");
    assertThat(e.getGstAmount()).isEqualByComparingTo("180.00");
    assertThat(page.getTotals().getGstEstimatedRows()).isEqualTo(1);
    assertThat(page.getTotals().getTaxable()).isEqualByComparingTo("1000.00");
  }

  @Test
  void dateByCreatedIncludesExpiredAttempts() {
    allOrders();

    AuditTransactionsPageResponse byPaid = list("paid", null, null, null);
    AuditTransactionsPageResponse byCreated = list("created", null, null, null);

    assertThat(ids(byPaid)).doesNotContain("f").containsExactlyInAnyOrder("a", "b", "c", "d", "e", "g");
    // b was created in October, so it is out of a created-date window.
    assertThat(ids(byCreated)).containsExactlyInAnyOrder("a", "c", "d", "e", "f", "g");
    AuditTransactionTotals totals = byCreated.getTotals();
    assertThat(totals.getDateBy()).isEqualTo("created");
    assertThat(totals.getCount()).isEqualTo(5);
    assertThat(totals.getCharged()).isEqualByComparingTo("7670");
    // Refunds stay dated by refundedAt, so b's refund counts though b was created before the range.
    assertThat(totals.getRefunded()).isEqualByComparingTo("3050");
  }

  @Test
  void rowsSortByDateKeyNewestFirst() {
    allOrders();
    tx("legacy-1", "UPI", "500", "2026-11-03T05:00:00Z", null);

    // g paid 18 Nov, e 15 Nov, d 12 Nov, c 10 Nov, b refunded 5 Nov (paid before range), legacy 3 Nov, a 2 Nov.
    assertThat(ids(list("paid", null, null, null))).containsExactly("g", "e", "d", "c", "b", "legacy-1", "a");
    assertThat(ids(list("created", null, null, null)))
        .containsExactly("g", "f", "e", "d", "c", "legacy-1", "a");
  }

  @Test
  void pagesAfterSortingAndLooksUpShopNamesOncePerPage() {
    allOrders();

    AuditTransactionsPageResponse page = service.list("paid", FROM, TO, null, null, null, null, null, 1, 4);

    assertThat(page.getTotalItems()).isEqualTo(6);
    assertThat(page.getTotalPages()).isEqualTo(2);
    assertThat(ids(page)).containsExactly("b", "a");
    assertThat(page.getTotals().getCount()).isEqualTo(5);
    verify(shopPort, times(1)).referralShops(anyCollection());
  }

  // ---- reads and validation ------------------------------------------------------------------

  @Test
  void shopIdWithoutDatesReadsTheShopsWholeHistory() {
    order("old", PlanPaymentConstants.STATUS_FULFILLED, "1180", "2025-01-02T05:00:00Z",
        "2025-01-02T05:05:00Z");
    PlanPaymentOrder other = order("other", PlanPaymentConstants.STATUS_FULFILLED, "590", "2026-11-02T05:00:00Z",
        "2026-11-02T05:05:00Z");
    other.setShopId("s2");
    expiredAttempt();
    tx("legacy-old", "UPI", "500", "2024-06-01T05:00:00Z", null);

    AuditTransactionsPageResponse page = service.list("created", null, null, null, null, "s1", null, null, 0, 25);

    assertThat(ids(page)).containsExactly("f", "old", "legacy-old");
    assertThat(page.getTotals().getCount()).isEqualTo(1);
    assertThat(page.getTotals().getCharged()).isEqualByComparingTo("1180");
    assertThat(page.getTotals().getLegacyCharged()).isEqualByComparingTo("500");
    verify(orderRepository).findByShopId("s1");
    verify(orderRepository, never()).findAuditByCreatedAt(any(), any());
    verify(orderRepository, never()).findAuditByPaidAt(any(), any());
  }

  @Test
  void shopIdWithDatesStaysInsideTheWindow() {
    order("old", PlanPaymentConstants.STATUS_FULFILLED, "1180", "2025-01-02T05:00:00Z", "2025-01-02T05:05:00Z");
    paidInRange();

    AuditTransactionsPageResponse page = service.list("paid", FROM, TO, null, null, "s1", null, null, 0, 25);

    assertThat(ids(page)).containsExactly("a");
    verify(orderRepository, never()).findByShopId(anyString());
  }

  @Test
  void defaultWindowIsTheLast30IstDays() {
    order("in", PlanPaymentConstants.STATUS_FULFILLED, "100", "2026-11-08T05:00:00Z", "2026-11-08T05:00:00Z");
    order("out", PlanPaymentConstants.STATUS_FULFILLED, "100", "2026-11-07T05:00:00Z", "2026-11-07T05:00:00Z");

    AuditTransactionsPageResponse page = service.list(null, null, null, null, null, null, null, null, null, null);

    assertThat(ids(page)).containsExactly("in");
    verify(orderRepository).findAuditByPaidAt(Instant.parse("2026-11-07T18:30:00Z"),
        Instant.parse("2026-12-07T18:30:00Z"));
  }

  @Test
  void rangeAbove366DaysIsRejected() {
    assertThatThrownBy(() -> service.list(null, LocalDate.parse("2025-01-01"), LocalDate.parse("2026-01-02"),
        null, null, null, null, null, 0, 25)).isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> service.list(null, TO, FROM, null, null, null, null, null, 0, 25))
        .isInstanceOf(ValidationException.class);
    service.list(null, LocalDate.parse("2025-01-01"), LocalDate.parse("2026-01-01"), null, null, null, null,
        null, 0, 25);
  }

  @Test
  void rawParametersAreValidatedByTheService() {
    assertThatThrownBy(() -> service.list("refunded", FROM, TO, null, null, null, null, null, 0, 25))
        .isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> service.csv(null, FROM, TO, "PAIDISH", null, null, null, null))
        .isInstanceOf(ValidationException.class);
    verify(orderRepository, never()).findAuditByPaidAt(any(), any());
  }

  // ---- CSV -----------------------------------------------------------------------------------

  @Test
  void csvHasHeaderAndRowsInListOrder() {
    paidInRange().setFailureReason("=HYPERLINK(\"x\")");
    paidBeforeRefundedInRange();

    String csv = new String(service.csv("paid", FROM, TO, null, null, null, null, null), StandardCharsets.UTF_8);

    String[] lines = csv.split("\r\n");
    assertThat(lines[0]).startsWith("﻿Order ID,Transaction ID,Created at,Paid at,Shop ID,Shop,Kind,");
    assertThat(lines).hasSize(3);
    assertThat(lines[1]).startsWith("b,");
    assertThat(lines[2]).startsWith("a,").contains("1180.00").contains("\"'=HYPERLINK(\"\"x\"\")\"");
  }
}
