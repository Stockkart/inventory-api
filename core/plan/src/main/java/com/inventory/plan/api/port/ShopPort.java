package com.inventory.plan.api.port;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Shop data the plan module needs. Implemented by the product module, which owns shops, so plan
 * does not depend on it.
 */
public interface ShopPort {

  Optional<ShopInfo> getShop(String shopId);

  void updatePlan(String shopId, String planId, Instant expiryDate);

  /** The shop that owns a referral code; the code must already be normalised. */
  Optional<ReferralShop> findByReferralCode(String referralCode);

  Optional<ReferralShop> getReferralShop(String shopId);

  /** Referral info of several shops in one read; unknown ids are left out. */
  List<ReferralShop> referralShops(Collection<String> shopIds);

  /** What a payment receipt prints about the shop; unknown shop gives empty. */
  Optional<ReceiptShop> getReceiptShop(String shopId);

  /**
   * Shops for the admin audit list. Default scope is approved and active shops; {@code
   * includeInactive} returns every shop. A null or blank {@code query} keeps all in scope,
   * otherwise it is a case-insensitive "contains" match on name, contact phone or shop id.
   */
  List<AdminShop> adminShops(String query, boolean includeInactive);

  /**
   * Minimal shop info needed for plan/usage logic. {@code verticalId} is the shop's business type;
   * null means a shop with none saved, which is treated as any business type except hr.
   */
  record ShopInfo(String shopId, String planId, Instant planExpiryDate, String verticalId) {

    public ShopInfo(String shopId, String planId, Instant planExpiryDate) {
      this(shopId, planId, planExpiryDate, null);
    }
  }

  /** The shop's name, GSTIN and phone as stored; any of them can be null. */
  record ReceiptShop(String name, String gstin, String phone) {}

  /** What referral logic needs about a shop: its code, and contacts for self-referral checks. */
  record ReferralShop(String shopId, String name, String referralCode, String contactEmail, String contactPhone) {}

  /**
   * One row of the admin shop audit; {@code state} is the shop status as stored, e.g. APPROVED. A
   * null {@code verticalId} means the shop has no business type saved.
   */
  record AdminShop(String shopId, String name, String state, boolean active, String contactPhone,
      String contactEmail, String planId, Instant planExpiryDate, Instant createdAt, String verticalId) {}
}
