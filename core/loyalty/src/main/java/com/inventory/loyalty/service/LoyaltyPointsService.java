package com.inventory.loyalty.service;

import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.exception.EntitlementException;
import com.inventory.loyalty.domain.model.LoyaltyPointsEntry;
import com.inventory.loyalty.domain.model.LoyaltySettings;
import com.inventory.loyalty.domain.repository.LoyaltyPointsRepository;
import com.inventory.loyalty.domain.repository.LoyaltySettingsRepository;
import com.inventory.plan.api.Entitlements;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * The points ledger. Writes run inside the bill's or the return's transaction, so a duplicate is
 * looked for first: a failed insert would abort the whole transaction.
 */
@Service
public class LoyaltyPointsService {

  static final int DEFAULT_BILLS_PER_DAY = 3;
  private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

  @Autowired
  private LoyaltySettingsRepository settings;

  @Autowired
  private LoyaltyPointsRepository points;

  @Autowired
  private Entitlements entitlements;

  Clock clock = Clock.systemUTC();

  /** @return the points this bill earned, 0 when it earns none */
  public int earn(String shopId, String memberId, String purchaseId, BigDecimal goodsAmount) {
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
    points.insert(entry(id, shopId, memberId, purchaseId, LoyaltyPointsEntry.Type.EARN, earned,
        goodsAmount, expiresAt, now));
    return earned;
  }

  public int balance(String shopId, String memberId) {
    Instant now = clock.instant();
    return points.findByShopIdAndMemberId(shopId, memberId).stream()
        .filter(e -> e.getExpiresAt() == null || e.getExpiresAt().isAfter(now))
        .mapToInt(LoyaltyPointsEntry::getPoints)
        .sum();
  }

  /**
   * Takes back the bill's points in proportion to all that has been returned so far, so several part
   * returns take exactly what one full return takes.
   */
  public void takeBack(String shopId, String purchaseId, String refundId, BigDecimal returnedAmount,
      boolean fullyReturned) {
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
    int due = fullyReturned
        ? earned.getPoints()
        : Math.min(earned.getPoints(), BigDecimal.valueOf(earned.getPoints()).multiply(returned)
            .divide(earned.getAmount(), 0, RoundingMode.DOWN)
            .intValue());
    points.insert(entry(id, shopId, earned.getMemberId(), purchaseId, LoyaltyPointsEntry.Type.BACK,
        taken - due, returnedAmount, earned.getExpiresAt(), clock.instant()));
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
