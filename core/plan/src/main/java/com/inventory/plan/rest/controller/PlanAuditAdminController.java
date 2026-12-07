package com.inventory.plan.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.common.heavy.HeavyKind;
import com.inventory.common.heavy.HeavyRequest;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.plan.rest.dto.response.AuditShopsPageResponse;
import com.inventory.plan.service.audit.ShopAuditQuery;
import com.inventory.plan.service.audit.ShopAuditService;
import com.inventory.plan.validation.AuditQueryValidator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Admins only: AdminAuthenticationInterceptor guards /api/v1/admin/**. */
@RestController
@RequestMapping("/api/v1/admin/audit")
@Latency(module = "plan")
@RecordRequestRate(module = "plan")
@RecordStatusCodes(module = "plan")
public class PlanAuditAdminController {

  @Autowired
  private ShopAuditService shopAuditService;

  @Autowired
  private AuditQueryValidator validator;

  /** One row per shop; {@code page} is zero-based, {@code size} defaults to 25 and is at most 100. */
  @GetMapping("/shops")
  public ResponseEntity<ApiResponse<AuditShopsPageResponse>> shops(
      @RequestParam(required = false) String q,
      @RequestParam(required = false) String status,
      @RequestParam(required = false) Integer expiringWithinDays,
      @RequestParam(required = false) String planCode,
      @RequestParam(required = false) Boolean hasAddOns,
      @RequestParam(required = false) Boolean includeInactive,
      @RequestParam(required = false) String sort,
      @RequestParam(required = false) Integer page,
      @RequestParam(required = false) Integer size) {
    ShopAuditQuery query = validator.shops(q, status, expiringWithinDays, planCode, hasAddOns,
        includeInactive, sort, page, size);
    return ResponseEntity.ok(ApiResponse.success(shopAuditService.list(query)));
  }

  /** Same filters and sort as the list, no paging, at most 5000 rows. */
  @HeavyRequest(HeavyKind.EXPORT)
  @GetMapping(value = "/shops/export", produces = "text/csv")
  public ResponseEntity<byte[]> shopsCsv(
      @RequestParam(required = false) String q,
      @RequestParam(required = false) String status,
      @RequestParam(required = false) Integer expiringWithinDays,
      @RequestParam(required = false) String planCode,
      @RequestParam(required = false) Boolean hasAddOns,
      @RequestParam(required = false) Boolean includeInactive,
      @RequestParam(required = false) String sort) {
    ShopAuditQuery query = validator.shops(q, status, expiringWithinDays, planCode, hasAddOns,
        includeInactive, sort, null, null);
    return ResponseEntity.ok()
        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment")
        .contentType(MediaType.parseMediaType("text/csv"))
        .body(shopAuditService.csv(query));
  }
}
