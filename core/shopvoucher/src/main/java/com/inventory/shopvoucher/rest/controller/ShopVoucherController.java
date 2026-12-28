package com.inventory.shopvoucher.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.entitlement.RequiresEntitlement;
import com.inventory.shopvoucher.rest.dto.request.CreateVoucherRequest;
import com.inventory.shopvoucher.rest.dto.request.VoucherActiveRequest;
import com.inventory.shopvoucher.rest.dto.response.VoucherListResponse;
import com.inventory.shopvoucher.rest.dto.response.VoucherResponse;
import com.inventory.shopvoucher.service.ShopVoucherService;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/shop-vouchers")
@Latency(module = "shopvoucher")
@RecordRequestRate(module = "shopvoucher")
@RecordStatusCodes(module = "shopvoucher")
public class ShopVoucherController {

  @Autowired
  private ShopVoucherService service;

  @GetMapping
  public ResponseEntity<ApiResponse<VoucherListResponse>> list(HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(service.list(shop(request), user(request))));
  }

  @PostMapping
  @RequiresEntitlement(PlanFeature.CRM_LOYALTY)
  public ResponseEntity<ApiResponse<VoucherResponse>> create(@RequestBody CreateVoucherRequest body,
      HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(service.create(shop(request), user(request), body)));
  }

  @PutMapping("/{code}/active")
  @RequiresEntitlement(PlanFeature.CRM_LOYALTY)
  public ResponseEntity<ApiResponse<VoucherResponse>> active(@PathVariable String code,
      @RequestBody VoucherActiveRequest body, HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(
        service.setActive(shop(request), user(request), code, body.getActive())));
  }

  @DeleteMapping("/{code}")
  @RequiresEntitlement(PlanFeature.CRM_LOYALTY)
  public ResponseEntity<ApiResponse<Void>> delete(@PathVariable String code, HttpServletRequest request) {
    service.delete(shop(request), user(request), code);
    return ResponseEntity.ok(ApiResponse.success(null));
  }

  private static String shop(HttpServletRequest request) {
    return (String) request.getAttribute("shopId");
  }

  private static String user(HttpServletRequest request) {
    return (String) request.getAttribute("userId");
  }
}
