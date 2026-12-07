package com.inventory.plan.service.audit;

import com.inventory.common.util.CsvWriter;
import com.inventory.plan.api.port.ShopPort;
import com.inventory.plan.api.port.ShopPort.ReferralShop;
import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.model.PlanTransaction;
import com.inventory.plan.domain.repository.PlanPaymentOrderRepository;
import com.inventory.plan.domain.repository.PlanTransactionRepository;
import com.inventory.plan.rest.dto.response.AuditTransactionRow;
import com.inventory.plan.rest.dto.response.AuditTransactionTotals;
import com.inventory.plan.rest.dto.response.AuditTransactionsPageResponse;
import com.inventory.plan.rest.dto.response.PlanMisResponse;
import com.inventory.plan.service.audit.TransactionAuditRows.Entry;
import com.inventory.plan.service.mis.PlanMisService;
import com.inventory.plan.utils.PlanOrderMoney;
import com.inventory.plan.utils.constants.CampaignConstants;
import com.inventory.plan.validation.AuditQueryValidator;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Admin audit list of plan payments: one row per payment order plus one per plan transaction with no
 * order (legacy payments and admin grants). Reads are bounded by the date range, or by one shop's
 * whole history; rows are merged, filtered, sorted and paged here. Totals are worked out the Revenue MIS
 * way through {@link PlanMisService#revenue}, so with {@code dateBy = paid} and no other filter they
 * equal Revenue MIS for the same range.
 */
@Service
public class TransactionAuditService {

  /** Most rows a CSV export holds; beyond it the first rows in sort order are written. */
  static final int CSV_MAX_ROWS = 5000;

  private static final List<String> CSV_HEADERS = List.of("Order ID", "Transaction ID", "Created at", "Paid at",
      "Shop ID", "Shop", "Kind", "Plan", "Items", "Subtotal", "Discount", "Upgrade credit", "Wallet credit",
      "Taxable", "GST", "GST estimated", "Amount", "Refunded", "Net", "Status", "Late payment", "Failure reason",
      "Receipt", "Provider", "Provider order ID", "Provider payment ID", "Payment method", "Refunded at",
      "Refund reason", "Refund source");

  @Autowired
  private AuditQueryValidator validator;

  @Autowired
  private PlanPaymentOrderRepository orderRepository;

  @Autowired
  private PlanTransactionRepository transactionRepository;

  @Autowired
  private ShopPort shopPort;

  /** GST rate inside plan prices, for orders and legacy rows that did not store their own split. */
  @Value("${plan.gst-rate-percent:18}")
  BigDecimal gstRatePercent = new BigDecimal("18");

  Clock clock = Clock.systemUTC();

  /** Validates the raw request parameters, then lists. */
  public AuditTransactionsPageResponse list(String dateBy, LocalDate from, LocalDate to, String status,
      Boolean refunded, String shopId, String kind, String query, Integer page, Integer size) {
    return list(validator.transactions(dateBy, from, to, status, refunded, shopId, kind, query, page, size,
        today()));
  }

  /** Validates the raw request parameters (no paging), then writes the CSV. */
  public byte[] csv(String dateBy, LocalDate from, LocalDate to, String status, Boolean refunded,
      String shopId, String kind, String query) {
    return csv(validator.transactions(dateBy, from, to, status, refunded, shopId, kind, query, null, null,
        today()));
  }

  AuditTransactionsPageResponse list(TransactionAuditQuery q) {
    Selection selection = select(q);
    List<AuditTransactionRow> rows = selection.rows();
    int total = rows.size();
    int from = (int) Math.min((long) q.page() * q.size(), total);
    List<AuditTransactionRow> page = rows.subList(from, Math.min(from + q.size(), total));
    addShopNames(page);
    return AuditTransactionsPageResponse.builder()
        .entries(page)
        .page(q.page())
        .size(q.size())
        .totalItems(total)
        .totalPages((int) Math.ceil(total / (double) q.size()))
        .totals(totals(selection, q))
        .build();
  }

  /** Same filters and sort as {@link #list}, no paging, at most {@value #CSV_MAX_ROWS} rows. */
  byte[] csv(TransactionAuditQuery q) {
    List<AuditTransactionRow> rows = select(q).rows();
    if (rows.size() > CSV_MAX_ROWS) {
      rows = rows.subList(0, CSV_MAX_ROWS);
    }
    addShopNames(rows);
    CsvWriter csv = new CsvWriter(CSV_HEADERS);
    for (AuditTransactionRow r : rows) {
      csv.row(r.getOrderId(), r.getTransactionId(), r.getCreatedAt(), r.getPaidAt(), r.getShopId(),
          r.getShopName(), r.getKind(), r.getPlanName(), r.getItemSummary(), r.getSubtotal(),
          r.getDiscountTotal(), r.getUpgradeCredit(), r.getWalletCredit(), r.getTaxableAmount(),
          r.getGstAmount(), r.getGstEstimated(), r.getAmount(), r.getRefundedAmount(), r.getNetAmount(),
          r.getStatus(), r.isLatePayment(), r.getFailureReason(), r.getReceiptNumber(), r.getProvider(),
          r.getProviderOrderId(), r.getProviderPaymentId(), r.getPaymentMethod(), r.getRefundedAt(),
          r.getRefundReason(), r.getRefundSource());
    }
    return csv.toBytes();
  }

  /**
   * The filtered data behind one request. {@code orders} and {@code orderless} are the listed rows;
   * {@code refundedOrders} and {@code refundedOrderless} are everything refunded in the range (some
   * were sold before it and are not listed when dating by created).
   */
  private record Selection(List<PlanPaymentOrder> orders, List<PlanTransaction> orderless,
      List<PlanPaymentOrder> refundedOrders, List<PlanTransaction> refundedOrderless, List<Entry> entries) {

    List<AuditTransactionRow> rows() {
      return entries.stream().map(Entry::row).toList();
    }
  }

  /**
   * Reads, filters and sorts. With a window: dating by paid lists sold orders paid in range plus any
   * order refunded in range; dating by created lists every order created in range; order-less
   * transactions are listed by createdAt either way. Without a window (one shop, no dates) the shop's
   * whole history is listed.
   */
  private Selection select(TransactionAuditQuery q) {
    List<PlanPaymentOrder> orders;
    List<PlanPaymentOrder> refundedOrders;
    List<PlanTransaction> orderless;
    List<PlanTransaction> refundedOrderless;
    if (!q.windowed()) {
      orders = orderRepository.findByShopId(q.shopId());
      refundedOrders = orders;
      orderless = transactionRepository.findByShopIdIn(List.of(q.shopId()));
      refundedOrderless = orderless;
    } else {
      Instant start = q.rangeStart();
      Instant end = q.rangeEnd();
      refundedOrders = orderRepository.findAuditByRefundedAt(start, end);
      orders = q.dateBy() == TransactionDateBy.PAID
          ? unionById(orderRepository.findAuditByPaidAt(start, end).stream()
              .filter(o -> PlanOrderMoney.SOLD_STATUSES.contains(o.getStatus())).toList(), refundedOrders)
          : orderRepository.findAuditByCreatedAt(start, end);
      orderless = transactionRepository.findByCreatedAtInRange(start, end);
      refundedOrderless = transactionRepository.findByRefundedAtInRange(start, end);
    }
    List<PlanPaymentOrder> listedOrders = orders.stream().filter(o -> TransactionAuditRows.matches(o, q)).toList();
    List<PlanTransaction> listedOrderless = filterOrderless(orderless, q);
    List<Entry> entries = Stream.concat(
            listedOrders.stream().map(o -> TransactionAuditRows.entry(o, q, gstRatePercent)),
            listedOrderless.stream().map(t -> TransactionAuditRows.entry(t, gstRatePercent)))
        .sorted(TransactionAuditRows.NEWEST_FIRST)
        .toList();
    return new Selection(listedOrders, listedOrderless,
        refundedOrders.stream().filter(o -> TransactionAuditRows.matches(o, q))
            .filter(o -> o.getRefundedAt() != null && q.inRange(o.getRefundedAt())).toList(),
        filterOrderless(refundedOrderless, q).stream()
            .filter(t -> t.getRefundedAt() != null && q.inRange(t.getRefundedAt())).toList(),
        entries);
  }

  private static List<PlanTransaction> filterOrderless(List<PlanTransaction> transactions, TransactionAuditQuery q) {
    return transactions.stream()
        .filter(AuditRules::isOrderless)
        .filter(t -> TransactionAuditRows.matches(t, q))
        .toList();
  }

  private static List<PlanPaymentOrder> unionById(List<PlanPaymentOrder> first, List<PlanPaymentOrder> second) {
    Map<String, PlanPaymentOrder> byId = new LinkedHashMap<>();
    Stream.concat(first.stream(), second.stream()).forEach(o -> byId.putIfAbsent(o.getId(), o));
    return List.copyOf(byId.values());
  }

  /**
   * Sold = listed orders in a sold status dated in range by {@code dateBy}; refunded = filtered orders
   * refunded in range. Both go through {@link PlanMisService#revenue}, the same code as Revenue MIS.
   */
  private AuditTransactionTotals totals(Selection s, TransactionAuditQuery q) {
    Function<PlanPaymentOrder, Instant> soldDate = q.dateBy() == TransactionDateBy.PAID
        ? PlanPaymentOrder::getPaidAt : PlanPaymentOrder::getCreatedAt;
    List<PlanPaymentOrder> sold = s.orders().stream()
        .filter(o -> PlanOrderMoney.SOLD_STATUSES.contains(o.getStatus()))
        .filter(o -> q.inRange(soldDate.apply(o)))
        .toList();
    PlanMisResponse.Revenue revenue = PlanMisService.revenue(sold, s.refundedOrders(), gstRatePercent);
    List<PlanTransaction> legacy = s.orderless().stream()
        .filter(t -> AuditRules.kindOf(t) == AuditKind.LEGACY).toList();
    return AuditTransactionTotals.builder()
        .count(revenue.getPaidOrders())
        .charged(revenue.getGrossRevenue())
        .taxable(revenue.getGrossTaxable())
        .gst(revenue.getGrossGst())
        .gstEstimatedRows(sold.stream().filter(PlanOrderMoney::gstEstimated).count())
        .refunded(revenue.getRefundedAmount())
        .net(revenue.getNetRevenue())
        .walletUsed(revenue.getWalletCreditApplied())
        .discounts(revenue.getDiscounts())
        .legacyCharged(sumAmounts(legacy.stream().filter(t -> t.getRefundedAt() == null)))
        .legacyRefunded(sumAmounts(s.refundedOrderless().stream()
            .filter(t -> AuditRules.kindOf(t) == AuditKind.LEGACY)))
        .grantCount(s.orderless().stream().filter(t -> AuditRules.kindOf(t) == AuditKind.GRANT).count())
        .dateBy(q.dateBy().param())
        .build();
  }

  private static BigDecimal sumAmounts(Stream<PlanTransaction> transactions) {
    return transactions.map(PlanTransaction::getAmount).filter(Objects::nonNull)
        .reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  /** One shop lookup for all the given rows. */
  private void addShopNames(List<AuditTransactionRow> rows) {
    if (rows.isEmpty()) {
      return;
    }
    Collection<String> shopIds = rows.stream().map(AuditTransactionRow::getShopId).filter(Objects::nonNull)
        .collect(Collectors.toSet());
    Map<String, String> names = shopPort.referralShops(shopIds).stream()
        .filter(shop -> shop.name() != null)
        .collect(Collectors.toMap(ReferralShop::shopId, ReferralShop::name, (a, b) -> a));
    rows.forEach(r -> r.setShopName(names.get(r.getShopId())));
  }

  private LocalDate today() {
    return LocalDate.now(clock.withZone(CampaignConstants.CAMPAIGN_ZONE));
  }
}
