package com.inventory.loyalty.service;

import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.exception.EntitlementException;
import com.inventory.common.exception.ValidationException;
import com.inventory.loyalty.api.LoyaltyPoints;
import com.inventory.loyalty.domain.model.LoyaltyPointsEntry;
import com.inventory.loyalty.domain.model.LoyaltySettings;
import com.inventory.loyalty.domain.repository.LoyaltyPointsRepository;
import com.inventory.loyalty.domain.repository.LoyaltySettingsRepository;
import com.inventory.loyalty.rest.dto.response.MemberResponse;
import com.inventory.plan.api.Entitlements;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * The points ledger. Writes run inside the bill's or the return's transaction, so a duplicate is
 * looked for first: a failed insert would abort the whole transaction.
 */
@Service
public class LoyaltyPointsService implements LoyaltyPoints {

  static final int DEFAULT_BILLS_PER_DAY = 3;
  private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

  @Autowired
  private LoyaltySettingsRepository settings;

  @Autowired
  private LoyaltyPointsRepository points;

  @Autowired
  private Entitlements entitlements;

  @Autowired
  private LoyaltyMemberService members;

  Clock clock = Clock.systemUTC();

  @Override
  public Match match(String shopId, String phone, String email) {
    if (!available(shopId)) {
      return new Match(Status.OFF, null);
    }
    MemberResponse found;
    try {
      found = members.lookup(shopId, phone, email);
    } catch (ValidationException e) {
      return new Match(Status.NOT_MEMBER, null);
    }
    if (!found.isEnabled()) {
      return new Match(Status.OFF, null);
    }
    if (!found.isMember()) {
      return new Match(Status.NOT_MEMBER, null);
    }
    return Boolean.TRUE.equals(found.getEmailMatches())
        ? new Match(Status.MATCHED, members.memberId(shopId, phone))
        : new Match(Status.EMAIL_MISMATCH, null);
  }

  /** @return the points this bill earned, 0 when it earns none */
  @Override
  public int earn(String shopId, String memberId, String purchaseId, BigDecimal goodsAmount, String userId) {
    String id = "EARN|" + purchaseId;
    LoyaltyPointsEntry before = points.findById(id).orElse(null);
    if (before != null) {
      return before.getPoints();
    }
    LoyaltySettings rules = settings.findById(shopId).orElse(null);
    if (rules == null || !rules.isEnabled() || rules.getEarnPoints() == null || rules.getEarnPerAmount() == null
        || rules.getEarnPerAmount().signum() <= 0 || goodsAmount == null || goodsAmount.signum() <= 0
        || (rules.getEarnMinimumBill() != null && goodsAmount.compareTo(rules.getEarnMinimumBill()) < 0)
        || !available(shopId)) {
      return 0;
    }
    Instant now = clock.instant();
    LocalDate today = LocalDate.ofInstant(now, IST);
    int limit = rules.getMaxEarningBillsPerDay() == null ? DEFAULT_BILLS_PER_DAY : rules.getMaxEarningBillsPerDay();
    if (points.countByShopIdAndMemberIdAndTypeAndCreatedAtGreaterThanEqual(
        shopId, memberId, LoyaltyPointsEntry.Type.EARN, today.atStartOfDay(IST).toInstant()) >= limit) {
      return 0;
    }
    int earned = goodsAmount.multiply(BigDecimal.valueOf(rules.getEarnPoints()))
        .divide(rules.getEarnPerAmount(), 0, RoundingMode.DOWN)
        .intValue();
    if (earned <= 0) {
      return 0;
    }
    Integer days = rules.getPointsExpiryDays();
    Instant expiresAt = days == null || days <= 0
        ? null
        : today.plusDays(days + 1L).atStartOfDay(IST).toInstant();
    LoyaltyPointsEntry row = entry(id, shopId, memberId, purchaseId, LoyaltyPointsEntry.Type.EARN, earned,
        goodsAmount, expiresAt, now);
    row.setMinimumBill(rules.getEarnMinimumBill());
    row.setCreatedBy(userId);
    points.insert(row);
    return earned;
  }

  @Override
  public int balance(String shopId, String memberId) {
    Integer total = points.unexpiredPoints(shopId, memberId, clock.instant());
    return total == null ? 0 : total;
  }

  /**
   * Takes back the bill's points in proportion to all that has been returned so far, so several part
   * returns take exactly what one full return takes.
   */
  @Override
  public void takeBack(String shopId, String purchaseId, String refundId, BigDecimal returnedAmount,
      boolean fullyReturned, String userId) {
    String id = "BACK|" + refundId;
    LoyaltyPointsEntry earned = points.findById("EARN|" + purchaseId).orElse(null);
    if (earned == null || points.findById(id).isPresent()) {
      return;
    }
    List<LoyaltyPointsEntry> before = points.findByShopIdAndPurchaseId(shopId, purchaseId).stream()
        .filter(e -> e.getType() == LoyaltyPointsEntry.Type.BACK)
        .toList();
    BigDecimal returned = before.stream()
        .map(LoyaltyPointsEntry::getAmount)
        .reduce(returnedAmount, BigDecimal::add);
    int taken = -before.stream().mapToInt(LoyaltyPointsEntry::getPoints).sum();
    // keep what the goods still with the customer would earn, so rounding never leaves a free point
    BigDecimal remaining = earned.getAmount().subtract(returned).max(BigDecimal.ZERO);
    boolean keepsNothing = fullyReturned
        || (earned.getMinimumBill() != null && remaining.compareTo(earned.getMinimumBill()) < 0);
    int keep = keepsNothing ? 0 : BigDecimal.valueOf(earned.getPoints()).multiply(remaining)
        .divide(earned.getAmount(), 0, RoundingMode.DOWN)
        .intValue();
    int due = taken - (earned.getPoints() - keep);
    // what was already spent cannot come out of the lot: it becomes a debt that does not expire
    int debt = due < 0 && earned.getExpiresAt() != null ? Math.max(0, -due - Math.max(0, leftInLot(shopId, earned.getMemberId(), purchaseId))) : 0;
    Instant now = clock.instant();
    LoyaltyPointsEntry row = entry(id, shopId, earned.getMemberId(), purchaseId, LoyaltyPointsEntry.Type.BACK,
        due + debt, returnedAmount, earned.getExpiresAt(), now);
    row.setCreatedBy(userId);
    points.insert(row);
    if (debt > 0) {
      LoyaltyPointsEntry owed = entry(id + "|debt", shopId, earned.getMemberId(), purchaseId,
          LoyaltyPointsEntry.Type.BACK, -debt, BigDecimal.ZERO, null, now);
      owed.setCreatedBy(userId);
      points.insert(owed);
    }
  }

  @Override
  public void spend(String shopId, String memberId, String purchaseId, int wanted,
      BigDecimal goodsAmount, String userId) {
    if (wanted <= 0 || points.findById("SPEND|" + purchaseId + "|0").isPresent()) {
      return;
    }
    Instant now = clock.instant();
    List<LoyaltyPointsEntry> live = unexpired(shopId, memberId, now);
    if (live.stream().mapToInt(LoyaltyPointsEntry::getPoints).sum() < wanted) {
      throw new ValidationException("The customer does not have that many points any more");
    }
    Map<String, Integer> left = new HashMap<>();
    Map<String, Instant> expiry = new HashMap<>();
    for (LoyaltyPointsEntry e : live) {
      left.merge(lot(e), e.getPoints(), Integer::sum);
      if (e.getExpiresAt() != null) {
        expiry.put(lot(e), e.getExpiresAt());
      }
    }
    List<String> order = left.keySet().stream()
        .sorted(Comparator.comparing((String l) -> expiry.get(l), Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(Comparator.naturalOrder()))
        .toList();
    int n = 0;
    int need = wanted;
    for (String lot : order) {
      int used = Math.min(need, left.get(lot));
      if (used <= 0) {
        continue;
      }
      LoyaltyPointsEntry row = entry("SPEND|" + purchaseId + "|" + n++, shopId, memberId, purchaseId,
          LoyaltyPointsEntry.Type.SPEND, -used, goodsAmount, expiry.get(lot), now);
      row.setLotPurchaseId(lot);
      row.setCreatedBy(userId);
      points.insert(row);
      need -= used;
      if (need == 0) {
        return;
      }
    }
  }

  @Override
  public void giveBack(String shopId, String purchaseId, String refundId, BigDecimal returnedAmount,
      boolean fullyReturned, String userId) {
    if (points.findById("GIVE|" + refundId + "|0").isPresent()) {
      return;
    }
    List<LoyaltyPointsEntry> rows = points.findByShopIdAndPurchaseId(shopId, purchaseId);
    List<LoyaltyPointsEntry> spent = rows.stream()
        .filter(e -> e.getType() == LoyaltyPointsEntry.Type.SPEND)
        .toList();
    if (spent.isEmpty()) {
      return;
    }
    List<LoyaltyPointsEntry> before = rows.stream()
        .filter(e -> e.getType() == LoyaltyPointsEntry.Type.GIVE)
        .toList();
    BigDecimal returned = before.stream()
        .map(LoyaltyPointsEntry::getAmount)
        .reduce(returnedAmount, BigDecimal::add);
    int total = -spent.stream().mapToInt(LoyaltyPointsEntry::getPoints).sum();
    BigDecimal goods = spent.get(0).getAmount();
    int due = fullyReturned || returned.compareTo(goods) >= 0
        ? total
        : BigDecimal.valueOf(total).multiply(returned).divide(goods, 0, RoundingMode.DOWN).intValue();
    int give = due - before.stream().mapToInt(LoyaltyPointsEntry::getPoints).sum();
    Map<String, Integer> givenByLot = new HashMap<>();
    before.forEach(e -> givenByLot.merge(lot(e), e.getPoints(), Integer::sum));
    Instant now = clock.instant();
    int n = 0;
    for (LoyaltyPointsEntry from : spent) {
      int back = Math.min(give, -from.getPoints() - givenByLot.getOrDefault(lot(from), 0));
      // the first row is written even with nothing to give: it records what has been returned
      if (back <= 0 && n > 0) {
        continue;
      }
      LoyaltyPointsEntry row = entry("GIVE|" + refundId + "|" + n, shopId, from.getMemberId(), purchaseId,
          LoyaltyPointsEntry.Type.GIVE, Math.max(back, 0), n == 0 ? returnedAmount : BigDecimal.ZERO,
          from.getExpiresAt(), now);
      row.setLotPurchaseId(lot(from));
      row.setCreatedBy(userId);
      points.insert(row);
      n++;
      give -= Math.max(back, 0);
    }
  }

  private List<LoyaltyPointsEntry> unexpired(String shopId, String memberId, Instant now) {
    return points.findByShopIdAndMemberId(shopId, memberId).stream()
        .filter(e -> e.getExpiresAt() == null || e.getExpiresAt().isAfter(now))
        .toList();
  }

  private int leftInLot(String shopId, String memberId, String lotPurchaseId) {
    return unexpired(shopId, memberId, clock.instant()).stream()
        .filter(e -> e.getExpiresAt() != null && lot(e).equals(lotPurchaseId))
        .mapToInt(LoyaltyPointsEntry::getPoints)
        .sum();
  }

  private static String lot(LoyaltyPointsEntry e) {
    return e.getLotPurchaseId() != null ? e.getLotPurchaseId() : e.getPurchaseId();
  }

  private boolean available(String shopId) {
    try {
      entitlements.requireFeature(shopId, PlanFeature.CRM_LOYALTY);
      return true;
    } catch (EntitlementException e) {
      return false;
    }
  }

  private static LoyaltyPointsEntry entry(String id, String shopId, String memberId, String purchaseId,
      LoyaltyPointsEntry.Type type, int value, BigDecimal amount, Instant expiresAt, Instant now) {
    LoyaltyPointsEntry entry = new LoyaltyPointsEntry();
    entry.setId(id);
    entry.setShopId(shopId);
    entry.setMemberId(memberId);
    entry.setPurchaseId(purchaseId);
    entry.setType(type);
    entry.setPoints(value);
    entry.setAmount(amount);
    entry.setExpiresAt(expiresAt);
    entry.setCreatedAt(now);
    return entry;
  }
}
