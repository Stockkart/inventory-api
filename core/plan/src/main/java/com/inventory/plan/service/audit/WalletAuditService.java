package com.inventory.plan.service.audit;

import com.inventory.common.util.CsvWriter;
import com.inventory.plan.api.port.ShopPort;
import com.inventory.plan.api.port.ShopPort.ReferralShop;
import com.inventory.plan.domain.model.ReferralReward;
import com.inventory.plan.domain.model.ShopCreditEntry;
import com.inventory.plan.domain.model.ShopCreditSource;
import com.inventory.plan.domain.repository.ReferralRewardRepository;
import com.inventory.plan.domain.repository.ShopCreditEntryRepository;
import com.inventory.plan.rest.dto.response.AuditWalletPageResponse;
import com.inventory.plan.rest.dto.response.AuditWalletRow;
import com.inventory.plan.rest.dto.response.PlanMisResponse;
import com.inventory.plan.service.mis.PlanMisService;
import com.inventory.plan.utils.constants.CampaignConstants;
import com.inventory.plan.validation.AuditQueryValidator;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Admin audit of the shop wallet ledger: one row per {@code shop_credit_entries} document. Reads are
 * bounded by the date range, or by one shop's whole history. Totals are the Revenue MIS wallet buckets
 * ({@link PlanMisService#wallet}) over every entry matching the filters, so with only a range they
 * equal Revenue MIS for the same range.
 */
@Service
public class WalletAuditService {

  /** Most rows a CSV export holds; beyond it the first rows in sort order are written. */
  static final int CSV_MAX_ROWS = 5000;

  /** Entries whose {@code sourceId} is a plan order id. */
  private static final Set<ShopCreditSource> ORDER_SOURCES = Set.of(ShopCreditSource.ORDER_RESERVATION,
      ShopCreditSource.RESERVATION_RELEASE, ShopCreditSource.ORDER_REDEMPTION, ShopCreditSource.ORDER_REFUND);

  /** Entries whose {@code sourceId} is a referral reward id. */
  private static final Set<ShopCreditSource> REFERRAL_SOURCES = Set.of(ShopCreditSource.REFERRAL_REWARD,
      ShopCreditSource.CLAWBACK);

  private static final Comparator<ShopCreditEntry> NEWEST_FIRST = Comparator
      .comparing(ShopCreditEntry::getCreatedAt, Comparator.nullsLast(Comparator.<Instant>reverseOrder()))
      .thenComparing(ShopCreditEntry::getId, Comparator.nullsLast(Comparator.<String>naturalOrder()));

  private static final List<String> CSV_HEADERS = List.of("Entry ID", "Created at", "Shop ID", "Shop", "Source",
      "Source ID", "Reference ID", "Amount", "Available change", "Reserved change", "Outstanding change",
      "Available after", "Reserved after", "Outstanding after", "Note", "Created by", "Linked order",
      "Referee shop", "Reward status");

  @Autowired
  private AuditQueryValidator validator;

  @Autowired
  private ShopCreditEntryRepository entryRepository;

  @Autowired
  private ReferralRewardRepository rewardRepository;

  @Autowired
  private ShopPort shopPort;

  @Autowired
  private PlanMisService planMisService;

  Clock clock = Clock.systemUTC();

  /** Validates the raw request parameters, then lists. */
  public AuditWalletPageResponse list(LocalDate from, LocalDate to, String shopId, String source, String query,
      Integer page, Integer size) {
    return list(validator.wallet(from, to, shopId, source, query, page, size, today()));
  }

  /** Validates the raw request parameters (no paging), then writes the CSV. */
  public byte[] csv(LocalDate from, LocalDate to, String shopId, String source, String query) {
    return csv(validator.wallet(from, to, shopId, source, query, null, null, today()));
  }

  AuditWalletPageResponse list(WalletAuditQuery q) {
    List<ShopCreditEntry> entries = select(q);
    int total = entries.size();
    int from = (int) Math.min((long) q.page() * q.size(), total);
    List<AuditWalletRow> page = rows(entries.subList(from, Math.min(from + q.size(), total)));
    PlanMisResponse.Wallet totals = PlanMisService.wallet(entries, planMisService.walletBalances());
    return AuditWalletPageResponse.builder()
        .entries(page)
        .page(q.page())
        .size(q.size())
        .totalItems(total)
        .totalPages((int) Math.ceil(total / (double) q.size()))
        .totals(totals)
        .build();
  }

  /** Same filters and sort as {@link #list}, no paging, at most {@value #CSV_MAX_ROWS} rows. */
  byte[] csv(WalletAuditQuery q) {
    List<ShopCreditEntry> entries = select(q);
    if (entries.size() > CSV_MAX_ROWS) {
      entries = entries.subList(0, CSV_MAX_ROWS);
    }
    CsvWriter csv = new CsvWriter(CSV_HEADERS);
    for (AuditWalletRow r : rows(entries)) {
      AuditWalletRow.Referral referral = r.getReferral();
      csv.row(r.getEntryId(), r.getCreatedAt(), r.getShopId(), r.getShopName(), r.getSource(), r.getSourceId(),
          r.getReferenceId(), r.getAmount(), r.getAvailableDelta(), r.getReservedDelta(), r.getOutstandingDelta(),
          r.getAvailableAfter(), r.getReservedAfter(), r.getOutstandingAfter(), r.getNote(),
          r.getCreatedByUserId(), r.getLinkedOrderId(), referral == null ? null : referral.getRefereeShopName(),
          referral == null ? null : referral.getStatus());
    }
    return csv.toBytes();
  }

  /** Reads (range, or one shop's whole history), filters and sorts newest first. Never reads everything. */
  private List<ShopCreditEntry> select(WalletAuditQuery q) {
    List<ShopCreditEntry> read = q.windowed()
        ? entryRepository.findByCreatedAtGreaterThanEqualAndCreatedAtLessThan(q.rangeStart(), q.rangeEnd())
        : entryRepository.findByShopIdOrderByCreatedAtDesc(q.shopId());
    return read.stream()
        .filter(e -> q.shopId() == null || q.shopId().equals(e.getShopId()))
        .filter(e -> q.source() == null || q.source() == e.getSource())
        .filter(e -> q.query() == null || contains(q.query(), e.getReferenceId(), e.getSourceId()))
        .sorted(NEWEST_FIRST)
        .toList();
  }

  /** Builds the rows with one reward read and one shop lookup for the whole set. */
  private List<AuditWalletRow> rows(List<ShopCreditEntry> entries) {
    if (entries.isEmpty()) {
      return List.of();
    }
    Set<String> rewardIds = entries.stream().filter(e -> REFERRAL_SOURCES.contains(e.getSource()))
        .map(ShopCreditEntry::getSourceId).filter(Objects::nonNull).collect(Collectors.toSet());
    Map<String, ReferralReward> rewards = rewardIds.isEmpty() ? Map.of()
        : rewardRepository.findAllById(rewardIds).stream()
            .collect(Collectors.toMap(ReferralReward::getId, Function.identity(), (a, b) -> a));
    Set<String> shopIds = new HashSet<>();
    entries.forEach(e -> shopIds.add(e.getShopId()));
    rewards.values().forEach(r -> shopIds.add(r.getRefereeShopId()));
    shopIds.remove(null);
    Map<String, String> names = shopPort.referralShops(shopIds).stream()
        .filter(shop -> shop.name() != null)
        .collect(Collectors.toMap(ReferralShop::shopId, ReferralShop::name, (a, b) -> a));
    return entries.stream().map(e -> row(e, names, rewards)).toList();
  }

  private static AuditWalletRow row(ShopCreditEntry e, Map<String, String> shopNames,
      Map<String, ReferralReward> rewards) {
    ReferralReward reward = REFERRAL_SOURCES.contains(e.getSource()) ? rewards.get(e.getSourceId()) : null;
    return AuditWalletRow.builder()
        .entryId(e.getId())
        .referenceId(e.getReferenceId())
        .createdAt(e.getCreatedAt())
        .shopId(e.getShopId())
        .shopName(shopNames.get(e.getShopId()))
        .source(e.getSource())
        .sourceId(e.getSourceId())
        .amount(e.getAmount())
        .availableDelta(e.getAvailableDelta())
        .reservedDelta(e.getReservedDelta())
        .outstandingDelta(e.getOutstandingDelta())
        .availableAfter(e.getAvailableAfter())
        .reservedAfter(e.getReservedAfter())
        .outstandingAfter(e.getOutstandingAfter())
        .note(e.getNote())
        .createdByUserId(e.getCreatedByUserId())
        .linkedOrderId(ORDER_SOURCES.contains(e.getSource()) ? e.getSourceId() : null)
        .referral(reward == null ? null : AuditWalletRow.Referral.builder()
            .refereeShopName(shopNames.get(reward.getRefereeShopId()))
            .status(reward.getStatus() == null ? null : reward.getStatus().name())
            .build())
        .build();
  }

  private static boolean contains(String needle, String... values) {
    String lower = needle.toLowerCase(Locale.ROOT);
    return Stream.of(values).anyMatch(v -> v != null && v.toLowerCase(Locale.ROOT).contains(lower));
  }

  private LocalDate today() {
    return LocalDate.now(clock.withZone(CampaignConstants.CAMPAIGN_ZONE));
  }
}
