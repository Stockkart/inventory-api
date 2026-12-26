package com.inventory.loyalty.service;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.EntitlementException;
import com.inventory.common.exception.ValidationException;
import com.inventory.loyalty.domain.model.LoyaltySettings;
import com.inventory.loyalty.domain.repository.LoyaltySettingsRepository;
import com.inventory.loyalty.rest.dto.response.LoyaltySettingsResponse;
import com.inventory.plan.api.Entitlements;
import com.inventory.user.api.ShopPermissions;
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
    return new LoyaltySettingsResponse(enabled(shopId), available(shopId));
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

  public LoyaltySettingsResponse update(String shopId, String userId, Boolean enabled) {
    if (!permissions.hasOwnerAccess(shopId, userId)) {
      throw new BaseException(ErrorCode.ACCESS_DENIED, "Only the shop owner can change loyalty settings");
    }
    if (enabled == null) {
      throw new ValidationException("Say whether loyalty is on or off");
    }
    repository.save(new LoyaltySettings(shopId, enabled, userId, Instant.now()));
    return new LoyaltySettingsResponse(enabled, true);
  }
}
