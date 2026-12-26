package com.inventory.loyalty.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.entitlement.RequiresEntitlement;
import com.inventory.loyalty.rest.dto.request.JoinCodeRequest;
import com.inventory.loyalty.rest.dto.request.JoinMemberRequest;
import com.inventory.loyalty.rest.dto.request.LookupMemberRequest;
import com.inventory.loyalty.rest.dto.response.JoinCodeResponse;
import com.inventory.loyalty.rest.dto.response.MemberResponse;
import com.inventory.loyalty.service.LoyaltyMemberService;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Members at the counter. The lookup is a POST so that an email never sits in a URL or its logs. */
@RestController
@RequestMapping("/api/v1/loyalty/members")
@Latency(module = "loyalty")
@RecordRequestRate(module = "loyalty")
@RecordStatusCodes(module = "loyalty")
@RequiresEntitlement(PlanFeature.CRM_LOYALTY)
public class LoyaltyMemberController {

  @Autowired
  private LoyaltyMemberService service;

  @PostMapping("/lookup")
  public ResponseEntity<ApiResponse<MemberResponse>> lookup(
      @RequestBody LookupMemberRequest body, HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(
        service.lookup(shopId(request), body.getPhone(), body.getEmail())));
  }

  @PostMapping("/code")
  public ResponseEntity<ApiResponse<JoinCodeResponse>> sendCode(
      @RequestBody JoinCodeRequest body, HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(
        service.sendCode(shopId(request), userId(request), body)));
  }

  @PostMapping
  public ResponseEntity<ApiResponse<MemberResponse>> join(
      @RequestBody JoinMemberRequest body, HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(service.join(shopId(request), userId(request), body)));
  }

  private static String shopId(HttpServletRequest request) {
    return (String) request.getAttribute("shopId");
  }

  private static String userId(HttpServletRequest request) {
    return (String) request.getAttribute("userId");
  }
}
