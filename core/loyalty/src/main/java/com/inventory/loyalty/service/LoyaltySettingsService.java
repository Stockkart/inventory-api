package com.inventory.loyalty.service;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.EntitlementException;
import com.inventory.common.exception.ValidationException;
import com.inventory.loyalty.domain.model.LoyaltySettings;
import com.inventory.loyalty.domain.repository.LoyaltySettingsRepository;
import com.inventory.loyalty.rest.dto.request.UpdateLoyaltySettingsRequest;
import com.inventory.loyalty.rest.dto.response.LoyaltySettingsResponse;
import com.inventory.plan.api.Entitlements;
import com.inventory.user.api.ShopPermissions;
import java.math.BigDecimal;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** The shop's loyalty switch. Any shop user reads it; only the owner changes it. */
@Service
public class LoyaltySettingsService {

  @Autowired
  private LoyaltySettingsRepository repository;

  @Autowired
  private ShopPermissions permissions;

  @Autowired
  private Entitlements entitlements;

  public boolean enabled(String shopId) {
    return repository.findById(shopId).map(LoyaltySettings::isEnabled).orElse(false);
  }

  public LoyaltySettingsResponse get(String shopId) {
    LoyaltySettings saved = repository.findById(shopId).orElseGet(LoyaltySettings::new);
    return response(saved, available(shopId));
  }

  /** Whether the shop's plan has loyalty, so screens can hide it without tripping the gate. */
  private boolean available(String shopId) {
    try {
      entitlements.requireFeature(shopId, PlanFeature.CRM_LOYALTY);
      return true;
    } catch (EntitlementException e) {
      return false;
    }
  }

  public LoyaltySettingsResponse update(String shopId, String userId, UpdateLoyaltySettingsRequest request) {
    if (!permissions.hasOwnerAccess(shopId, userId)) {
      throw new BaseException(ErrorCode.ACCESS_DENIED, "Only the shop owner can change loyalty settings");
    }
    if (request == null || request.getEnabled() == null) {
      throw new ValidationException("Say whether loyalty is on or off");
    }
    validate(request);
    LoyaltySettings settings = repository.findById(shopId).orElseGet(LoyaltySettings::new);
    settings.setShopId(shopId);
    settings.setEnabled(request.getEnabled());
    if (request.getEarnPoints() != null) {
      settings.setEarnPoints(request.getEarnPoints());
    }
    if (request.getEarnPerAmount() != null) {
      settings.setEarnPerAmount(request.getEarnPerAmount());
    }
    if (request.getEarnMinimumBill() != null) {
      settings.setEarnMinimumBill(request.getEarnMinimumBill());
    }
    if (request.getPointsExpiryDays() != null) {
      settings.setPointsExpiryDays(request.getPointsExpiryDays());
    }
    if (request.getMaxEarningBillsPerDay() != null) {
      settings.setMaxEarningBillsPerDay(request.getMaxEarningBillsPerDay());
    }
    settings.setUpdatedBy(userId);
    settings.setUpdatedAt(Instant.now());
    repository.save(settings);
    return response(settings, true);
  }

  private static void validate(UpdateLoyaltySettingsRequest r) {
    if ((r.getEarnPoints() != null && (r.getEarnPoints() < 1 || r.getEarnPoints() > 1000))
        || (r.getEarnPerAmount() != null && r.getEarnPerAmount().compareTo(BigDecimal.ONE) < 0)
        || (r.getEarnMinimumBill() != null && r.getEarnMinimumBill().signum() < 0)
        || (r.getPointsExpiryDays() != null && (r.getPointsExpiryDays() < 0 || r.getPointsExpiryDays() > 3650))
        || (r.getMaxEarningBillsPerDay() != null && r.getMaxEarningBillsPerDay() < 1)) {
      throw new ValidationException("Check the loyalty rules: points 1 to 1000, amount at least 1, "
          + "days 0 to 3650, at least one bill a day");
    }
  }

  private static LoyaltySettingsResponse response(LoyaltySettings s, boolean available) {
    return new LoyaltySettingsResponse(s.isEnabled(), available, s.getEarnPoints(), s.getEarnPerAmount(),
        s.getEarnMinimumBill(), s.getPointsExpiryDays(), s.getMaxEarningBillsPerDay());
  }
}
