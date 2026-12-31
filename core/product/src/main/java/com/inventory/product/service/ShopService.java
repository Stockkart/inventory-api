package com.inventory.product.service;

import com.inventory.common.audit.AuditUserType;
import com.inventory.common.audit.AuditEntry;
import com.inventory.common.audit.AuditService;
import com.inventory.common.audit.AuditSource;
import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceExistsException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.plan.api.Referrals;
import com.inventory.common.util.ReferralCodes;
import com.inventory.product.domain.model.Shop;
import com.inventory.product.domain.repository.ShopRepository;
import com.inventory.product.rest.dto.request.RegisterShopRequest;
import com.inventory.product.rest.dto.request.ShopApprovalRequest;
import com.inventory.product.rest.dto.request.UpdateShopRequest;
import com.inventory.product.rest.dto.response.ShopApprovalResponse;
import com.inventory.product.rest.dto.response.ShopDetailResponse;
import com.inventory.product.rest.dto.response.ShopRegistrationResponse;
import com.inventory.product.domain.model.Location;
import com.inventory.product.mapper.ShopMapper;
import com.inventory.product.service.vertical.VerticalCatalogService;
import com.inventory.product.validation.ShopValidator;
import com.inventory.user.domain.model.UserRole;
import com.inventory.user.domain.repository.UserAccountRepository;
import com.inventory.user.service.UserShopMembershipService;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.user.utils.constants.UserMetricsConstants;
import java.util.Collection;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;

@Service
@Slf4j
@Transactional(readOnly = true)
public class ShopService {

  @Autowired
  private ShopRepository shopRepository;

  @Autowired
  private ShopMapper shopMapper;

  @Autowired
  private ShopValidator shopValidator;

  @Autowired
  private UserAccountRepository userAccountRepository;

  @Autowired
  @Lazy
  private UserShopMembershipService membershipService;

  @Value("${plan.trial-days:3}")
  private int trialDays;

  @Autowired
  private com.inventory.accounting.api.AccountingFacade accountingFacade;

  @Autowired
  private VerticalCatalogService verticalCatalogService;

  @Autowired
  private MetricsWrapper metrics;

  @Autowired
  private AuditService auditService;

  @Autowired
  @Lazy
  private Referrals referralAttributionService;

  @Transactional
  public ShopRegistrationResponse register(RegisterShopRequest request, String userId) {
    try {
      // Input validation using ShopValidator
      shopValidator.validateRegisterRequest(request);

      if (userId == null || userId.trim().isEmpty()) {
        throw new ValidationException("User ID is required");
      }

      // Check for existing shops with the same contact email
      // Allow duplicate only when the registering user owns ALL shops with that email (multi-shop)
      for (Shop existingShop : shopRepository.findAllByContactEmail(request.getContactEmail())) {
        if (!membershipService.hasOwnerAccess(userId, existingShop.getShopId())) {
          throw new ResourceExistsException("A shop with this contact email already exists");
        }
      }

      com.inventory.user.domain.model.UserAccount userAccount = userAccountRepository.findById(userId)
          .orElseThrow(() -> new ResourceNotFoundException("User", "userId", userId));
      // Checked before the shop is saved so a rejected staff account leaves no orphan shop behind
      shopValidator.validateUserCanRegisterShop(userAccount);

      // Multi-shop: user can own multiple shops - no "already has shop" check

      log.info("Registering new shop: {} for user: {}", request.getName(), userId);

      // Map request to entity using MapStruct (sets defaults: APPROVED, active=true)
      // MongoDB will auto-generate the shopId as ObjectId
      Shop shop = shopMapper.toEntity(request);
      VerticalCatalogService.VerticalPin vertical =
          verticalCatalogService.resolveForNewShop(request.getVerticalId());
      shop.setVerticalId(vertical.verticalId());
      shop.setPluginVersion(vertical.pluginVersion());
      shop.setUserLimit(0); // Can be set later if needed
      shop.setPlanId(null); // Trial: no plan purchased yet
      shop.setPlanExpiryDate(Instant.now().plus(trialDays, ChronoUnit.DAYS)); // trial from config

      referralAttributionService.checkReferral(request.getReferredByCode(), request.getReferredByName());

      // Save shop first
      shop = saveWithNewReferralCode(shop);

      // Add membership (multi-shop)
      membershipService.addMembership(userId, shop.getShopId(), UserRole.OWNER,
          UserShopMembershipService.RELATIONSHIP_OWNER);

      // Update user account with shopId as active shop (backward compatible)
      shopMapper.updateUserAccountWithShopId(userAccount, shop.getShopId());
      userAccount.setRole(UserRole.OWNER);
      userAccount.setUpdatedAt(Instant.now());
      userAccountRepository.save(userAccount);

      log.info("Successfully registered shop with ID: {} and updated user account: {}", shop.getShopId(), userId);

      metrics.record(
          UserMetricsConstants.SHOPS_CREATED,
          1,
          "module",
          UserMetricsConstants.MODULE);

      try {
        referralAttributionService.attribute(
            shop.getShopId(), userId, request.getReferredByCode(), request.getReferredByName());
      } catch (Exception ex) {
        log.error("Failed to record referral attribution for shop {}: {}", shop.getShopId(), ex.getMessage(), ex);
      }

      if (accountingFacade != null) {
        try {
          accountingFacade.seedChartOfAccounts(shop.getShopId());
        } catch (Exception ex) {
          log.warn(
              "Failed to seed chart of accounts for shop {}: {}",
              shop.getShopId(),
              ex.getMessage());
        }
      }

      return shopMapper.toRegistrationResponse(shop);

    } catch (ValidationException | ResourceExistsException e) {
      log.warn("Shop registration validation failed: {}", e.getMessage());
      throw e;
    } catch (DataAccessException e) {
      log.error("Database error while registering shop: {}", e.getMessage(), e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "Error registering shop");
    } catch (Exception e) {
      log.error("Unexpected error while registering shop: {}", e.getMessage(), e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "An unexpected error occurred");
    }
  }

  /** Inserts the shop with a fresh referral code, drawing a new one if the code is already taken. */
  private Shop saveWithNewReferralCode(Shop shop) {
    for (int attempt = 1; ; attempt++) {
      shop.setReferralCode(ReferralCodes.generate());
      try {
        return shopRepository.save(shop);
      } catch (DuplicateKeyException e) {
        if (attempt >= ReferralCodes.MAX_ATTEMPTS || !String.valueOf(e.getMessage()).contains("referralCode")) {
          throw e;
        }
        log.warn("Referral code collision on attempt {}; retrying", attempt);
      }
    }
  }

  public Optional<ShopReferralInfo> findReferralShopByCode(String referralCode) {
    return shopRepository.findByReferralCode(referralCode).map(ShopService::toReferralInfo);
  }

  public Optional<ShopReferralInfo> getReferralShop(String shopId) {
    return shopRepository.findById(shopId).map(ShopService::toReferralInfo);
  }

  /** Referral info of several shops, read in one query with only the referral fields. */
  public List<ShopReferralInfo> getReferralShops(Collection<String> shopIds) {
    if (shopIds == null || shopIds.isEmpty()) {
      return List.of();
    }
    return shopRepository.findReferralFieldsByShopIdIn(shopIds).stream().map(ShopService::toReferralInfo).toList();
  }

  private static ShopReferralInfo toReferralInfo(Shop shop) {
    return new ShopReferralInfo(
        shop.getShopId(), shop.getName(), shop.getReferralCode(), shop.getContactEmail(), shop.getContactPhone());
  }

  /** The shop's name, GSTIN and contact phone, for a payment receipt. */
  public Optional<ShopReceiptInfo> getReceiptShop(String shopId) {
    return shopRepository.findById(shopId)
        .map(shop -> new ShopReceiptInfo(shop.getName(), shop.getGstinNo(), shop.getContactPhone()));
  }

  /**
   * Shops for the admin audit list, read once with only the fields shown. The query is matched in
   * Java as plain text (name, contact phone or shop id, case-insensitive), never as a regex.
   */
  public List<ShopAdminInfo> getAdminShops(String query, boolean includeInactive) {
    List<Shop> shops = includeInactive
        ? shopRepository.findAdminFields()
        : shopRepository.findAdminFieldsApprovedActive();
    String needle = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
    return shops.stream()
        .filter(shop -> needle.isEmpty() || containsIgnoreCase(shop.getName(), needle)
            || containsIgnoreCase(shop.getContactPhone(), needle) || containsIgnoreCase(shop.getShopId(), needle))
        .map(shop -> new ShopAdminInfo(shop.getShopId(), shop.getName(), shop.getStatus(), shop.isActive(),
            shop.getContactPhone(), shop.getContactEmail(), shop.getPlanId(), shop.getPlanExpiryDate(),
            shop.getCreatedAt(), shop.getVerticalId()))
        .toList();
  }

  private static boolean containsIgnoreCase(String value, String lowerNeedle) {
    return value != null && value.toLowerCase(Locale.ROOT).contains(lowerNeedle);
  }

  public record ShopAdminInfo(String shopId, String name, String state, boolean active, String contactPhone,
      String contactEmail, String planId, Instant planExpiryDate, Instant createdAt, String verticalId) {}

  public record ShopReceiptInfo(String name, String gstin, String phone) {}

  public record ShopReferralInfo(
      String shopId, String name, String referralCode, String contactEmail, String contactPhone) {}

  /**
   * Approve or reject a shop. Platform-admin action: only a SUPER_USER caller may run it.
   *
   * @param callerRole role of the authenticated caller (request attribute {@code userRole})
   * @param actorUserId the caller, recorded on the audit entry
   */
  @Transactional
  public ShopApprovalResponse approve(String shopId, ShopApprovalRequest request, UserRole callerRole,
      String actorUserId) {
    // Outside the try block so the 403 is not re-wrapped as a 500 by the catch-all below
    shopValidator.validateCanApproveShops(callerRole);
    try {
      // Input validation using ShopValidator
      shopValidator.validateApprovalRequest(shopId, request);

      log.debug("Processing shop approval for shop ID: {}", shopId);

      // Find the shop
      Shop shop = shopRepository.findById(shopId)
          .orElseThrow(() -> new ResourceNotFoundException("Shop", "id", shopId));

      // Check if already in the requested state
      if (request.isApprove() && "ACTIVE".equals(shop.getStatus())) {
        log.warn("Shop {} is already approved", shopId);
        return shopMapper.toApprovalResponse(shop);
      }

      if (!request.isApprove() && "REJECTED".equals(shop.getStatus())) {
        log.warn("Shop {} is already rejected", shopId);
        return shopMapper.toApprovalResponse(shop);
      }

      Map<String, Object> before = approvalState(shop);

      // Update shop status
      shop.setActive(request.isApprove());
      shop.setStatus(request.isApprove() ? "ACTIVE" : "REJECTED");

      // Set user limit if approving
      if (request.isApprove()) {
        if (request.getUserLimit() <= 0) {
          throw new ValidationException("User limit must be greater than 0 when approving a shop");
        }
        shop.setUserLimit(request.getUserLimit());
        shop.setApprovedAt(Instant.now());
        log.info("Approving shop with ID: {} and user limit: {}", shopId, request.getUserLimit());
      } else {
        log.info("Rejecting shop with ID: {}", shopId);
      }

      shop = shopRepository.save(shop);
      log.info("Successfully updated shop status to: {}", shop.getStatus());

      auditService.record(AuditEntry.builder()
          .actorUserId(actorUserId)
          .actorType(AuditUserType.USER)
          .action(request.isApprove() ? "SHOP_APPROVED" : "SHOP_REJECTED")
          .targetType("SHOP")
          .targetId(shopId)
          .before(before)
          .after(approvalState(shop))
          .source(AuditSource.ADMIN_UI)
          .build());

      return shopMapper.toApprovalResponse(shop);

    } catch (ValidationException | ResourceNotFoundException e) {
      log.warn("Shop approval validation failed: {}", e.getMessage());
      throw e;
    } catch (DataAccessException e) {
      log.error("Database error while processing shop approval: {}", e.getMessage(), e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "Error processing shop approval");
    } catch (Exception e) {
      log.error("Unexpected error while processing shop approval: {}", e.getMessage(), e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "An unexpected error occurred");
    }
  }

  private static Map<String, Object> approvalState(Shop shop) {
    Map<String, Object> state = new LinkedHashMap<>();
    state.put("status", shop.getStatus());
    state.put("active", shop.isActive());
    state.put("userLimit", shop.getUserLimit());
    return state;
  }

  /**
   * Get shop plan info for plan module. Used by ShopProviderImpl adapter.
   */
  @Transactional(readOnly = true)
  public Optional<ShopPlanInfo> getShopPlanInfo(String shopId) {
    return shopRepository.findById(shopId)
        .map(shop -> new ShopPlanInfo(
            shop.getShopId(), shop.getPlanId(), shop.getPlanExpiryDate(), shop.getVerticalId()));
  }

  /**
   * Update shop's plan. Used by ShopProviderImpl adapter.
   */
  @Transactional
  public void updatePlan(String shopId, String planId, Instant expiryDate) {
    Shop shop = shopRepository.findById(shopId)
        .orElseThrow(() -> new ResourceNotFoundException("Shop", "id", shopId));
    shop.setPlanId(planId);
    shop.setPlanExpiryDate(expiryDate);
    shopRepository.save(shop);
  }

  /**
   * Get shop name. Used by ShopServiceAdapterImpl.
   */
  @Transactional(readOnly = true)
  public String getShopName(String shopId) {
    return shopRepository.findById(shopId).map(Shop::getName).orElse(null);
  }

  /**
   * Check if shop exists. Used by ShopServiceAdapterImpl.
   */
  @Transactional(readOnly = true)
  public boolean shopExists(String shopId) {
    return shopRepository.existsById(shopId);
  }

  /**
   * Shop summary for the login response. Used by ShopServiceAdapterImpl.
   */
  @Transactional(readOnly = true)
  public com.inventory.user.service.ShopServiceAdapter.ShopSummary getShopSummary(String shopId) {
    return shopRepository.findById(shopId)
        .map(shop -> new com.inventory.user.service.ShopServiceAdapter.ShopSummary(shop.getName(),
            addressLine(shop.getLocation())))
        .orElse(null);
  }

  /**
   * The shop address on one line, parts in the same order as on invoices and credit notes
   * (primary, secondary, city, state, PIN); null when no part is stored.
   */
  static String addressLine(Location location) {
    if (location == null) {
      return null;
    }
    List<String> parts = new ArrayList<>();
    for (String part : new String[] {location.getPrimaryAddress(), location.getSecondaryAddress(),
        location.getCity(), location.getState(), location.getPin()}) {
      if (part != null && !part.isBlank()) {
        parts.add(part.trim());
      }
    }
    return parts.isEmpty() ? null : String.join(", ", parts);
  }

  /** DTO for plan module. A null {@code verticalId} means the shop has no business type saved. */
  public record ShopPlanInfo(String shopId, String planId, Instant planExpiryDate, String verticalId) {}

  /**
   * Get shop detail by id. Caller must have access to the shop.
   */
  @Transactional(readOnly = true)
  public ShopDetailResponse getShopDetail(String shopId, String userId) {
    shopValidator.validateShopAccess(membershipService.hasAccess(userId, shopId));
    Shop shop = shopRepository.findById(shopId)
        .orElseThrow(() -> new ResourceNotFoundException("Shop", "id", shopId));
    return shopMapper.toShopDetailResponse(shop);
  }

  /**
   * Update shop tagline and/or location. Only provided fields are updated.
   */
  @Transactional
  public ShopDetailResponse update(String shopId, UpdateShopRequest request, String userId) {
    shopValidator.validateUpdateRequest(request);
    shopValidator.validateShopAccess(membershipService.hasAccess(userId, shopId));
    Shop shop = shopRepository.findById(shopId)
        .orElseThrow(() -> new ResourceNotFoundException("Shop", "id", shopId));

    if (request.getTagline() != null) {
      shop.setTagline(request.getTagline().trim().isEmpty() ? null : request.getTagline().trim());
    }
    if (request.getLocation() != null) {
      Location loc = shopMapper.toLocation(request.getLocation());
      if (loc.getCountry() == null || loc.getCountry().trim().isEmpty()) {
        loc.setCountry("IND");
      }
      shop.setLocation(loc);
    }

    shop = shopRepository.save(shop);
    log.info("Updated shop {} (tagline/location) for user {}", shopId, userId);
    return shopMapper.toShopDetailResponse(shop);
  }
}

