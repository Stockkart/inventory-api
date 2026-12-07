package com.inventory.plan.service.audit;

import com.inventory.common.util.CsvWriter;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.plan.api.port.ShopPort.ReferralShop;
import com.inventory.plan.domain.model.ReferralAttribution;
import com.inventory.plan.domain.model.ReferralReward;
import com.inventory.plan.domain.repository.ReferralAttributionRepository;
import com.inventory.plan.domain.repository.ReferralRewardRepository;
import com.inventory.plan.rest.dto.response.AuditReferralInfo;
import com.inventory.plan.rest.dto.response.AuditReferredShop;
import com.inventory.plan.rest.dto.response.AuditShopDetailResponse;
import com.inventory.plan.rest.dto.response.AuditTermRow;
import com.inventory.plan.rest.dto.response.AuditWalletBalances;
import com.inventory.plan.utils.constants.PlanPaymentConstants;
import java.math.BigDecimal;
import java.util.Optional;
import com.inventory.plan.api.port.ShopPort;
import com.inventory.plan.api.port.ShopPort.AdminShop;
import com.inventory.plan.domain.model.Plan;
import com.inventory.plan.domain.model.PlanPaymentOrder;
import com.inventory.plan.domain.model.PlanTransaction;
import com.inventory.plan.domain.model.ShopAddOn;
import com.inventory.plan.domain.model.ShopCredit;
import com.inventory.plan.domain.model.ShopSubscription;
import com.inventory.plan.domain.repository.PlanPaymentOrderRepository;
import com.inventory.plan.domain.repository.PlanRepository;
import com.inventory.plan.domain.repository.PlanTransactionRepository;
import com.inventory.plan.domain.repository.ShopAddOnRepository;
import com.inventory.plan.domain.repository.ShopCreditRepository;
import com.inventory.plan.domain.repository.ShopSubscriptionRepository;
import com.inventory.plan.rest.dto.response.AuditAddOnRow;
import com.inventory.plan.rest.dto.response.AuditShopRow;
import com.inventory.plan.rest.dto.response.AuditShopsPageResponse;
import com.inventory.plan.rest.dto.response.AuditShopsSummary;
import com.inventory.plan.utils.PlanOrderMoney;
import com.inventory.plan.utils.constants.CampaignConstants;
import com.inventory.plan.validation.AuditQueryValidator;
import com.inventory.user.api.ShopOwners;
import com.inventory.user.api.ShopOwners.ShopOwner;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Admin audit list of shops: one row per shop with plan, expiry, payments, wallet and add-ons. The
 * shop count is small, so the list reads the in-scope shops' data in batches, builds every row, and
 * filters, sorts and pages here; the summary counts the whole scope.
 */
@Service
public class ShopAuditService {

  /** Most rows a CSV export holds; beyond it the first rows in sort order are written. */
  static final int CSV_MAX_ROWS = 5000;

  private static final DateTimeFormatter ADD_ON_DATE =
      DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH).withZone(CampaignConstants.CAMPAIGN_ZONE);
  private static final List<String> CSV_HEADERS = List.of("Shop ID", "Shop", "Shop state", "Shop phone",
      "Shop email", "Owner", "Owner phone", "Owner email", "Status", "Plan code", "Plan", "Expires at",
      "Expiry mismatch", "Days left", "Last paid at", "Last paid amount", "Lifetime paid",
      "Lifetime paid cash", "Lifetime paid wallet", "Wallet available", "Active add-ons");

  @Autowired
  private AuditQueryValidator validator;

  @Autowired
  private ShopPort shopPort;

  @Autowired
  private ShopOwners shopOwners;

  @Autowired
  private ShopSubscriptionRepository subscriptionRepository;

  @Autowired
  private ShopAddOnRepository addOnRepository;

  @Autowired
  private PlanPaymentOrderRepository orderRepository;

  @Autowired
  private PlanTransactionRepository transactionRepository;

  @Autowired
  private ShopCreditRepository creditRepository;

  @Autowired
  private PlanRepository planRepository;

  @Autowired
  private ReferralAttributionRepository attributionRepository;

  @Autowired
  private ReferralRewardRepository rewardRepository;

  Clock clock = Clock.systemUTC();

  /** Validates the raw request parameters, then lists. */
  public AuditShopsPageResponse list(String query, String status, Integer expiringWithinDays, String planCode,
      Boolean hasAddOns, Boolean includeInactive, String sort, Integer page, Integer size) {
    return list(validator.shops(query, status, expiringWithinDays, planCode, hasAddOns, includeInactive, sort,
        page, size));
  }

  /** Validates the raw request parameters (no paging), then writes the CSV. */
  public byte[] csv(String query, String status, Integer expiringWithinDays, String planCode,
      Boolean hasAddOns, Boolean includeInactive, String sort) {
    return csv(validator.shops(query, status, expiringWithinDays, planCode, hasAddOns, includeInactive, sort,
        null, null));
  }

  public AuditShopsPageResponse list(ShopAuditQuery q) {
    List<AuditShopRow> scope = rowsInScope(q.includeInactive());
    List<AuditShopRow> matching = filterAndSort(scope, q);
    int total = matching.size();
    int from = (int) Math.min((long) q.page() * q.size(), total);
    List<AuditShopRow> page = matching.subList(from, Math.min(from + q.size(), total));
    addOwners(page);
    return AuditShopsPageResponse.builder()
        .entries(page)
        .page(q.page())
        .size(q.size())
        .totalItems(total)
        .totalPages((int) Math.ceil(total / (double) q.size()))
        .summary(summary(scope))
        .build();
  }

  /** Same filters and sort as {@link #list}, no paging, at most {@value #CSV_MAX_ROWS} rows. */
  public byte[] csv(ShopAuditQuery q) {
    List<AuditShopRow> rows = filterAndSort(rowsInScope(q.includeInactive()), q);
    if (rows.size() > CSV_MAX_ROWS) {
      rows = rows.subList(0, CSV_MAX_ROWS);
    }
    addOwners(rows);
    CsvWriter csv = new CsvWriter(CSV_HEADERS);
    for (AuditShopRow r : rows) {
      csv.row(r.getShopId(), r.getShopName(), r.getShopState(), new CsvWriter.Phone(r.getShopPhone()),
          r.getShopEmail(), r.getOwnerName(), new CsvWriter.Phone(r.getOwnerPhone()), r.getOwnerEmail(),
          r.getStatus(), r.getPlanCode(), r.getPlanName(), r.getExpiresAt(), r.isExpiryMismatch(),
          r.getDaysLeft(), r.getLastPaidAt(), r.getLastPaidAmount(), r.getLifetimePaid(),
          r.getLifetimePaidCash(), r.getLifetimePaidWallet(), r.getWalletAvailable(),
          addOnsText(r.getActiveAddOns()));
    }
    return csv.toBytes();
  }

  /** One shop with its whole history; 404 when no shop has the id. */
  public AuditShopDetailResponse detail(String shopId) {
    Instant now = clock.instant();
    AdminShop shop = shopPort.adminShops(null, true).stream()
        .filter(s -> s.shopId().equals(shopId)).findFirst()
        .orElseThrow(() -> new ResourceNotFoundException("Shop", "id", shopId));
    ShopAuditRows.Data data = read(List.of(shop), List.of(shopId));
    AuditShopRow row = ShopAuditRows.build(shop, data, now);
    addOwners(List.of(row));
    return AuditShopDetailResponse.builder()
        .shop(row)
        .subscriptionHistory(history(shopId, data))
        .allAddOns(data.addOns().getOrDefault(shopId, List.of()).stream()
            .sorted(Comparator.comparing(ShopAddOn::getPurchasedAt, Comparator.nullsLast(Comparator.reverseOrder())))
            .map(a -> allAddOnRow(a, now)).toList())
        .referral(referral(shopId))
        .wallet(wallet(data.wallets().get(shopId)))
        .build();
  }

  private List<AuditTermRow> history(String shopId, ShopAuditRows.Data data) {
    Set<String> refundedOrderIds = data.orders().getOrDefault(shopId, List.of()).stream()
        .filter(o -> PlanPaymentConstants.STATUS_REFUNDED.equals(o.getStatus()))
        .map(PlanPaymentOrder::getId).collect(Collectors.toSet());
    return transactionRepository.findByShopIdIn(List.of(shopId)).stream()
        .sorted(Comparator.comparing(PlanTransaction::getCreatedAt, Comparator.nullsLast(Comparator.reverseOrder())))
        .map(t -> AuditTermRow.builder()
            .planCode(t.getPlanCode())
            .planName(t.getPlanName())
            .termStartsAt(t.getTermStartsAt())
            .termEndsAt(t.getTermEndsAt())
            .amount(t.getAmount())
            .createdAt(t.getCreatedAt())
            .refundedAt(t.getRefundedAt())
            .paymentOrderId(t.getPaymentOrderId())
            .tag(termTag(t, refundedOrderIds))
            .build())
        .toList();
  }

  private static AuditTermTag termTag(PlanTransaction t, Set<String> refundedOrderIds) {
    if (AuditRules.isAdminGrant(t)) {
      return AuditTermTag.GRANT;
    }
    boolean refunded = t.getRefundedAt() != null
        || (t.getPaymentOrderId() != null && refundedOrderIds.contains(t.getPaymentOrderId()));
    return refunded ? AuditTermTag.REFUNDED : AuditTermTag.PAID;
  }

  private static AuditAddOnRow allAddOnRow(ShopAddOn a, Instant now) {
    AuditAddOnRow row = ShopAuditRows.addOnRow(a, now);
    row.setActive(a.getRevokedAt() == null && a.isLive(now));
    row.setRevokedAt(a.getRevokedAt());
    return row;
  }

  private AuditReferralInfo referral(String shopId) {
    Optional<ReferralAttribution> attribution = attributionRepository.findByRefereeShopId(shopId);
    String referrerId = attribution.map(ReferralAttribution::getReferrerShopId).orElse(null);
    List<ReferralReward> rewards = rewardRepository.findByReferrerShopIdOrderByCreatedAtDesc(shopId);
    Set<String> ids = new HashSet<>();
    if (referrerId != null) {
      ids.add(referrerId);
    }
    rewards.forEach(r -> ids.add(r.getRefereeShopId()));
    Map<String, String> names = ids.isEmpty() ? Map.of() : shopPort.referralShops(ids).stream()
        .filter(shop -> shop.name() != null)
        .collect(Collectors.toMap(ReferralShop::shopId, ReferralShop::name, (a, b) -> a));
    return AuditReferralInfo.builder()
        .referredBy(referrerId == null ? null : names.get(referrerId))
        .referredShops(rewards.stream().map(r -> AuditReferredShop.builder()
            .refereeShopName(names.get(r.getRefereeShopId()))
            .rewardAmount(r.getRewardAmount())
            .status(r.getStatus())
            .createdAt(r.getCreatedAt())
            .creditedAt(r.getCreditedAt())
            .build()).toList())
        .build();
  }

  private static AuditWalletBalances wallet(ShopCredit credit) {
    return AuditWalletBalances.builder()
        .available(orZero(credit == null ? null : credit.getAvailableBalance()))
        .reserved(orZero(credit == null ? null : credit.getReservedBalance()))
        .outstandingClawback(orZero(credit == null ? null : credit.getOutstandingClawback()))
        .build();
  }

  private static BigDecimal orZero(BigDecimal v) {
    return v == null ? BigDecimal.ZERO : v;
  }

  private List<AuditShopRow> rowsInScope(boolean includeInactive) {
    Instant now = clock.instant();
    List<AdminShop> shops = shopPort.adminShops(null, includeInactive);
    if (shops.isEmpty()) {
      return List.of();
    }
    List<String> ids = shops.stream().map(AdminShop::shopId).toList();
    ShopAuditRows.Data data = read(shops, ids);
    return shops.stream().map(s -> ShopAuditRows.build(s, data, now)).toList();
  }

  private ShopAuditRows.Data read(List<AdminShop> shops, List<String> ids) {
    Map<String, ShopSubscription> subs = subscriptionRepository.findByShopIdIn(ids).stream()
        .collect(Collectors.toMap(ShopSubscription::getShopId, Function.identity(), (a, b) -> a));
    Map<String, List<ShopAddOn>> addOns = addOnRepository.findByShopIdIn(ids).stream()
        .collect(Collectors.groupingBy(ShopAddOn::getShopId));
    Map<String, List<PlanPaymentOrder>> orders =
        orderRepository.findByShopIdInAndStatusIn(ids, PlanOrderMoney.SOLD_STATUSES).stream()
            .collect(Collectors.groupingBy(PlanPaymentOrder::getShopId));
    Map<String, List<PlanTransaction>> orderless = transactionRepository.findByShopIdIn(ids).stream()
        .filter(AuditRules::isOrderless)
        .collect(Collectors.groupingBy(PlanTransaction::getShopId));
    Map<String, ShopCredit> wallets = creditRepository.findBalancesByIdIn(ids).stream()
        .collect(Collectors.toMap(ShopCredit::getShopId, Function.identity(), (a, b) -> a));
    return new ShopAuditRows.Data(subs, addOns, orders, orderless, wallets, plans(shops, subs));
  }

  /** One batched read of the plan catalogue entries the shops point to. */
  private Map<String, Plan> plans(List<AdminShop> shops, Map<String, ShopSubscription> subs) {
    Set<String> planIds = new HashSet<>();
    for (AdminShop shop : shops) {
      ShopSubscription sub = subs.get(shop.shopId());
      String planId = sub != null ? sub.getPlanId() : shop.planId();
      if (planId != null) {
        planIds.add(planId);
      }
    }
    if (planIds.isEmpty()) {
      return Map.of();
    }
    return planRepository.findAllById(planIds).stream()
        .collect(Collectors.toMap(Plan::getId, Function.identity(), (a, b) -> a));
  }

  private List<AuditShopRow> filterAndSort(List<AuditShopRow> scope, ShopAuditQuery q) {
    return scope.stream().filter(r -> matches(r, q)).sorted(comparator(q.sort())).toList();
  }

  private static boolean matches(AuditShopRow r, ShopAuditQuery q) {
    if (q.query() != null && !containsQuery(r, q.query().toLowerCase(Locale.ROOT))) {
      return false;
    }
    if (q.status() != null && r.getStatus() != q.status()) {
      return false;
    }
    if (q.expiringWithinDays() != null && !ShopAuditRows.expiringWithin(r, q.expiringWithinDays())) {
      return false;
    }
    if (q.planCode() != null && !q.planCode().equalsIgnoreCase(r.getPlanCode())) {
      return false;
    }
    return q.hasAddOns() == null || q.hasAddOns() == !r.getActiveAddOns().isEmpty();
  }

  private static boolean containsQuery(AuditShopRow r, String needle) {
    return Stream.of(r.getShopName(), r.getShopPhone(), r.getShopId()).anyMatch(
        v -> v != null && v.toLowerCase(Locale.ROOT).contains(needle));
  }

  private static Comparator<AuditShopRow> comparator(ShopAuditSort sort) {
    Comparator<AuditShopRow> byName = Comparator.comparing(
        (AuditShopRow r) -> Objects.toString(r.getShopName(), "").toLowerCase(Locale.ROOT));
    Comparator<AuditShopRow> tieBreak = byName.thenComparing(AuditShopRow::getShopId);
    return switch (sort) {
      case NAME -> tieBreak;
      case LAST_PAID_AT -> Comparator.comparing(AuditShopRow::getLastPaidAt,
          Comparator.nullsLast(Comparator.<Instant>reverseOrder())).thenComparing(tieBreak);
      case EXPIRES_AT -> Comparator.comparing(AuditShopRow::getExpiresAt,
          Comparator.nullsLast(Comparator.<Instant>naturalOrder())).thenComparing(tieBreak);
    };
  }

  private static AuditShopsSummary summary(List<AuditShopRow> scope) {
    return AuditShopsSummary.builder()
        .total(scope.size())
        .trial(count(scope, r -> r.getStatus() == ShopDisplayStatus.TRIAL))
        .activePaid(count(scope, r -> r.getStatus() == ShopDisplayStatus.ACTIVE))
        .expiringIn7Days(count(scope, r -> ShopAuditRows.expiringWithin(r, 7)))
        .expiringIn30Days(count(scope, r -> ShopAuditRows.expiringWithin(r, 30)))
        .trialEnded(count(scope, r -> r.getStatus() == ShopDisplayStatus.TRIAL_ENDED))
        .planExpired(count(scope, r -> r.getStatus() == ShopDisplayStatus.PLAN_EXPIRED))
        .expiryMismatch(count(scope, AuditShopRow::isExpiryMismatch))
        .build();
  }

  private static long count(Collection<AuditShopRow> rows, Predicate<AuditShopRow> test) {
    return rows.stream().filter(test).count();
  }

  /** One owner lookup for all the given rows. */
  private void addOwners(List<AuditShopRow> rows) {
    if (rows.isEmpty()) {
      return;
    }
    Map<String, ShopOwner> owners = shopOwners.ownersOf(rows.stream().map(AuditShopRow::getShopId).toList());
    for (AuditShopRow r : rows) {
      ShopOwner owner = owners.get(r.getShopId());
      if (owner != null) {
        r.setOwnerName(owner.name());
        r.setOwnerPhone(owner.phone());
        r.setOwnerEmail(owner.email());
      }
    }
  }

  /** {@code code ×qty (remaining N, until dd MMM yyyy)} joined by {@code "; "}. */
  private static String addOnsText(List<AuditAddOnRow> addOns) {
    return addOns.stream().map(a -> {
      StringBuilder text = new StringBuilder(a.getCode()).append(" ×").append(a.getQuantity());
      List<String> details = new ArrayList<>();
      if (a.getRemainingCredits() != null) {
        details.add("remaining " + a.getRemainingCredits());
      }
      if (a.getExpiresAt() != null) {
        details.add("until " + ADD_ON_DATE.format(a.getExpiresAt()));
      }
      if (!details.isEmpty()) {
        text.append(" (").append(String.join(", ", details)).append(')');
      }
      return text.toString();
    }).collect(Collectors.joining("; "));
  }
}
