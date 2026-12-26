package com.inventory.loyalty.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.entitlement.RequiresEntitlement;
import com.inventory.loyalty.rest.dto.request.UpdateLoyaltySettingsRequest;
import com.inventory.loyalty.rest.dto.response.LoyaltySettingsResponse;
import com.inventory.loyalty.service.LoyaltySettingsService;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Reading is open to every shop user, so a shop without the module can be shown how to get it. */
@RestController
@RequestMapping("/api/v1/loyalty/settings")
@Latency(module = "loyalty")
@RecordRequestRate(module = "loyalty")
@RecordStatusCodes(module = "loyalty")
public class LoyaltySettingsController {

  @Autowired
  private LoyaltySettingsService service;

  @GetMapping
  public ResponseEntity<ApiResponse<LoyaltySettingsResponse>> get(HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(service.get((String) request.getAttribute("shopId"))));
  }

  @PutMapping
  @RequiresEntitlement(PlanFeature.CRM_LOYALTY)
  public ResponseEntity<ApiResponse<LoyaltySettingsResponse>> update(
      @RequestBody UpdateLoyaltySettingsRequest body, HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(service.update(
        (String) request.getAttribute("shopId"), (String) request.getAttribute("userId"), body.getEnabled())));
  }
}
