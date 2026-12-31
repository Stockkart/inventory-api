package com.inventory.plan.rest.controller;


import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.common.constants.ErrorCode;
import com.inventory.common.dto.response.ApiResponse;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.plan.rest.dto.request.RecordUsageRequest;
import com.inventory.plan.rest.dto.response.AddOnResponse;
import com.inventory.plan.rest.dto.response.PlanResponse;
import com.inventory.plan.rest.dto.response.PlanTransactionResponse;
import com.inventory.plan.rest.dto.response.ShopAddOnResponse;
import com.inventory.plan.rest.dto.response.ShopEntitlementsResponse;
import com.inventory.plan.rest.dto.response.ShopPlanStatusResponse;
import com.inventory.plan.rest.dto.response.UsageResponse;
import com.inventory.plan.service.AddOnCatalogueService;
import com.inventory.plan.service.EntitlementGuard;
import com.inventory.plan.service.ShopAddOnService;
import com.inventory.plan.service.PlanService;
import com.inventory.plan.service.PurchaseHistoryService;
import com.inventory.plan.service.UsageService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import com.inventory.plan.service.OrderPricingService;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/plans")
@Latency(module = "plan")
@RecordRequestRate(module = "plan")
@RecordStatusCodes(module = "plan")
public class PlanController {

  @Autowired
  private PlanService planService;

  @Autowired
  private PurchaseHistoryService purchaseHistoryService;

  @Autowired
  private OrderPricingService orderPricingService;

  @Autowired
  private UsageService usageService;

  @Autowired
  private EntitlementGuard entitlementGuard;

  @Autowired
  private AddOnCatalogueService addOnCatalogueService;

  @Autowired
  private ShopAddOnService shopAddOnService;

  @GetMapping
  public ResponseEntity<ApiResponse<List<PlanResponse>>> listPlans() {
    return ResponseEntity.ok(ApiResponse.success(planService.listPlans()));
  }

  /** The plans of the signed-in shop's business type. */
  @GetMapping("/shop/available")
  public ResponseEntity<ApiResponse<List<PlanResponse>>> listShopPlans(HttpServletRequest httpRequest) {
    String shopId = getShopId(httpRequest);
    return ResponseEntity.ok(ApiResponse.success(planService.listPlansForShop(shopId)));
  }

  /**
   * Add-ons on sale. With {@code planCode}, each carries {@code eligible}/{@code ineligibleReason}
   * for a cart that buys that plan.
   */
  @GetMapping("/addons")
  public ResponseEntity<ApiResponse<List<AddOnResponse>>> listAddOns(
      @RequestParam(required = false) String planCode) {
    return ResponseEntity.ok(ApiResponse.success(StringUtils.hasText(planCode)
        ? orderPricingService.addOnOptionsForPlan(planCode)
        : addOnCatalogueService.listActive()));
  }

  @GetMapping("/{planId}")
  public ResponseEntity<ApiResponse<PlanResponse>> getPlan(@PathVariable String planId) {
    return ResponseEntity.ok(ApiResponse.success(planService.getPlan(planId)));
  }

  @GetMapping("/shop/status")
  public ResponseEntity<ApiResponse<ShopPlanStatusResponse>> getShopPlanStatus(HttpServletRequest httpRequest) {
    String shopId = getShopId(httpRequest);
    return ResponseEntity.ok(ApiResponse.success(planService.getShopPlanStatus(shopId)));
  }

  @GetMapping("/shop/entitlements")
  public ResponseEntity<ApiResponse<ShopEntitlementsResponse>> getShopEntitlements(HttpServletRequest httpRequest) {
    String shopId = getShopId(httpRequest);
    return ResponseEntity.ok(ApiResponse.success(entitlementGuard.describe(shopId)));
  }

  /** Add-ons on sale with whether the shop can buy each on its own now (top-up on the current plan). */
  @GetMapping("/shop/addon-options")
  public ResponseEntity<ApiResponse<List<AddOnResponse>>> getShopAddOnOptions(HttpServletRequest httpRequest) {
    String shopId = getShopId(httpRequest);
    return ResponseEntity.ok(ApiResponse.success(orderPricingService.addOnOptionsForShop(shopId)));
  }

  @GetMapping("/shop/addons")
  public ResponseEntity<ApiResponse<List<ShopAddOnResponse>>> getShopAddOns(HttpServletRequest httpRequest) {
    String shopId = getShopId(httpRequest);
    return ResponseEntity.ok(ApiResponse.success(shopAddOnService.describe(shopId)));
  }

  @GetMapping("/shop/{shopId}/suggested")
  public ResponseEntity<ApiResponse<PlanResponse>> getSuggestedPlan(
      @PathVariable String shopId,
      HttpServletRequest httpRequest) {
    requireAuth(httpRequest);
    return ResponseEntity.ok(ApiResponse.success(planService.getSuggestedPlan(shopId)));
  }

  @GetMapping("/shop/transactions")
  public ResponseEntity<ApiResponse<List<PlanTransactionResponse>>> listPlanTransactions(HttpServletRequest httpRequest) {
    String shopId = getShopId(httpRequest);
    return ResponseEntity.ok(ApiResponse.success(purchaseHistoryService.forShop(shopId)));
  }

  @GetMapping("/shop/usage")
  public ResponseEntity<ApiResponse<UsageResponse>> getCurrentUsage(HttpServletRequest httpRequest) {
    String shopId = getShopId(httpRequest);
    return ResponseEntity.ok(ApiResponse.success(usageService.getCurrentUsage(shopId)));
  }

  @PutMapping("/shop/usage")
  public ResponseEntity<ApiResponse<UsageResponse>> recordUsage(
      @RequestBody RecordUsageRequest request,
      HttpServletRequest httpRequest) {
    String shopId = getShopId(httpRequest);
    return ResponseEntity.ok(ApiResponse.success(usageService.recordUsage(shopId, request)));
  }

  private void requireAuth(HttpServletRequest httpRequest) {
    String userId = (String) httpRequest.getAttribute("userId");
    if (StringUtils.isEmpty(userId)) {
      throw new AuthenticationException(ErrorCode.UNAUTHORIZED, "User not authenticated");
    }
  }

  private String getShopId(HttpServletRequest httpRequest) {
    String shopId = (String) httpRequest.getAttribute("shopId");
    if (StringUtils.isEmpty(shopId)) {
      throw new AuthenticationException(ErrorCode.UNAUTHORIZED, "Shop not selected or user not authenticated");
    }
    return shopId;
  }
}
