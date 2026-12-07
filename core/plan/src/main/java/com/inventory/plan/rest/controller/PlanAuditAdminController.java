package com.inventory.plan.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.common.heavy.HeavyKind;
import com.inventory.common.heavy.HeavyRequest;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.plan.rest.dto.response.AuditShopDetailResponse;
import com.inventory.plan.rest.dto.response.AuditShopsPageResponse;
import com.inventory.plan.rest.dto.response.AuditTransactionsPageResponse;
import com.inventory.plan.rest.dto.response.AuditWalletPageResponse;
import com.inventory.plan.service.audit.ShopAuditService;
import com.inventory.plan.service.audit.TransactionAuditService;
import com.inventory.plan.service.audit.WalletAuditService;
import java.time.LocalDate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.format.annotation.DateTimeFormat;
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
@RequestMapping("/api/v1/admin/audit")
@Latency(module = "plan")
@RecordRequestRate(module = "plan")
@RecordStatusCodes(module = "plan")
public class PlanAuditAdminController {

  @Autowired
  private ShopAuditService shopAuditService;

  @Autowired
  private TransactionAuditService transactionAuditService;

  @Autowired
  private WalletAuditService walletAuditService;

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
    return ResponseEntity.ok(ApiResponse.success(shopAuditService.list(q, status, expiringWithinDays, planCode,
        hasAddOns, includeInactive, sort, page, size)));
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
    return ResponseEntity.ok()
        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment")
        .contentType(MediaType.parseMediaType("text/csv"))
        .body(shopAuditService.csv(q, status, expiringWithinDays, planCode, hasAddOns,
            includeInactive, sort));
  }

  /** One shop with its subscription history, add-ons, referrals and wallet; 404 for an unknown id. */
  @GetMapping("/shops/{shopId}")
  public ResponseEntity<ApiResponse<AuditShopDetailResponse>> shop(@PathVariable String shopId) {
    return ResponseEntity.ok(ApiResponse.success(shopAuditService.detail(shopId)));
  }

  /**
   * One row per plan payment order and per order-less plan transaction, with MIS-matching totals.
   * {@code from}/{@code to} are inclusive IST days (default last 30, at most 366); {@code shopId}
   * without dates lists the shop's whole history.
   */
  @GetMapping("/transactions")
  public ResponseEntity<ApiResponse<AuditTransactionsPageResponse>> transactions(
      @RequestParam(required = false) String dateBy,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
      @RequestParam(required = false) String status,
      @RequestParam(required = false) Boolean refunded,
      @RequestParam(required = false) String shopId,
      @RequestParam(required = false) String kind,
      @RequestParam(required = false) String q,
      @RequestParam(required = false) Integer page,
      @RequestParam(required = false) Integer size) {
    return ResponseEntity.ok(ApiResponse.success(transactionAuditService.list(dateBy, from, to, status, refunded,
        shopId, kind, q, page, size)));
  }

  /** Same filters and sort as the list, no paging, at most 5000 rows. */
  @HeavyRequest(HeavyKind.EXPORT)
  @GetMapping(value = "/transactions/export", produces = "text/csv")
  public ResponseEntity<byte[]> transactionsCsv(
      @RequestParam(required = false) String dateBy,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
      @RequestParam(required = false) String status,
      @RequestParam(required = false) Boolean refunded,
      @RequestParam(required = false) String shopId,
      @RequestParam(required = false) String kind,
      @RequestParam(required = false) String q) {
    return ResponseEntity.ok()
        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment")
        .contentType(MediaType.parseMediaType("text/csv"))
        .body(transactionAuditService.csv(dateBy, from, to, status, refunded, shopId, kind, q));
  }

  /**
   * One row per wallet ledger entry, with Revenue MIS wallet totals of the whole filtered set.
   * {@code from}/{@code to} are inclusive IST days (default last 30, at most 366); {@code shopId}
   * without dates lists the shop's whole history.
   */
  @GetMapping("/wallet")
  public ResponseEntity<ApiResponse<AuditWalletPageResponse>> wallet(
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
      @RequestParam(required = false) String shopId,
      @RequestParam(required = false) String source,
      @RequestParam(required = false) String q,
      @RequestParam(required = false) Integer page,
      @RequestParam(required = false) Integer size) {
    return ResponseEntity.ok(ApiResponse.success(walletAuditService.list(from, to, shopId, source, q, page, size)));
  }

  /** Same filters and sort as the list, no paging, at most 5000 rows. */
  @HeavyRequest(HeavyKind.EXPORT)
  @GetMapping(value = "/wallet/export", produces = "text/csv")
  public ResponseEntity<byte[]> walletCsv(
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
      @RequestParam(required = false) String shopId,
      @RequestParam(required = false) String source,
      @RequestParam(required = false) String q) {
    return ResponseEntity.ok()
        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment")
        .contentType(MediaType.parseMediaType("text/csv"))
        .body(walletAuditService.csv(from, to, shopId, source, q));
  }
}
