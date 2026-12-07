package com.inventory.user.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.common.heavy.HeavyKind;
import com.inventory.common.heavy.HeavyRequest;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.user.rest.dto.response.AuditUserDetailResponse;
import com.inventory.user.rest.dto.response.AuditUsersPageResponse;
import com.inventory.user.service.UserAuditService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Admins only: AdminAuthenticationInterceptor guards /api/v1/admin/**. */
@RestController
@RequestMapping("/api/v1/admin/audit/users")
@Latency(module = "user")
@RecordRequestRate(module = "user")
@RecordStatusCodes(module = "user")
public class UserAuditAdminController {

  @Autowired
  private UserAuditService userAuditService;

  /** One row per user account; {@code page} is zero-based, {@code size} defaults to 25 and is at most 100. */
  @GetMapping
  public ResponseEntity<ApiResponse<AuditUsersPageResponse>> users(
      @RequestParam(required = false) String q,
      @RequestParam(required = false) String role,
      @RequestParam(required = false) String shopId,
      @RequestParam(required = false) Boolean active,
      @RequestParam(required = false) String membership,
      @RequestParam(required = false) Boolean multiShop,
      @RequestParam(required = false) String sort,
      @RequestParam(required = false) Integer page,
      @RequestParam(required = false) Integer size) {
    return ResponseEntity.ok(ApiResponse.success(
        userAuditService.list(q, role, shopId, active, membership, multiShop, sort, page, size)));
  }

  /** Same filters and sort as the list, no paging, at most 5000 rows. */
  @HeavyRequest(HeavyKind.EXPORT)
  @GetMapping(value = "/export", produces = "text/csv")
  public ResponseEntity<byte[]> usersCsv(
      @RequestParam(required = false) String q,
      @RequestParam(required = false) String role,
      @RequestParam(required = false) String shopId,
      @RequestParam(required = false) Boolean active,
      @RequestParam(required = false) String membership,
      @RequestParam(required = false) Boolean multiShop,
      @RequestParam(required = false) String sort) {
    return ResponseEntity.ok()
        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment")
        .contentType(MediaType.parseMediaType("text/csv"))
        .body(userAuditService.csv(q, role, shopId, active, membership, multiShop, sort));
  }

  /** One user with pending invitations and join requests; 404 for an unknown id. */
  @GetMapping("/{userId}")
  public ResponseEntity<ApiResponse<AuditUserDetailResponse>> user(@PathVariable String userId) {
    return ResponseEntity.ok(ApiResponse.success(userAuditService.detail(userId)));
  }
}
