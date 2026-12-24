package com.inventory.product.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.product.rest.dto.request.RecordCafeWasteRequest;
import com.inventory.product.rest.dto.request.SaveCafeStockCountRequest;
import com.inventory.product.rest.dto.response.CafeStockCountResponse;
import com.inventory.product.rest.dto.response.CafeStockReportResponse;
import com.inventory.product.rest.dto.response.CafeStockSheetResponse;
import com.inventory.product.rest.dto.response.CafeWasteResponse;
import com.inventory.product.service.vertical.CafeStockCountService;
import com.inventory.product.service.vertical.CafeWasteService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Throw away (any staff member) and stock counts (owner, manager or admin; checked in the
 * service). shopId and userId come from request attributes.
 */
@RestController
@Latency(module = "product")
@RecordRequestRate(module = "product")
@RecordStatusCodes(module = "product")
@RequestMapping("/api/v1/cafe")
public class CafeStockController {

  private final CafeWasteService wasteService;
  private final CafeStockCountService countService;

  public CafeStockController(CafeWasteService wasteService, CafeStockCountService countService) {
    this.wasteService = wasteService;
    this.countService = countService;
  }

  @PostMapping("/waste")
  public ResponseEntity<ApiResponse<CafeWasteResponse>> throwAway(
      @RequestBody RecordCafeWasteRequest body, HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(wasteService.record(shopId(request), userId(request), body)));
  }

  @GetMapping("/counts/sheet")
  public ResponseEntity<ApiResponse<CafeStockSheetResponse>> sheet(HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(countService.sheet(shopId(request), userId(request))));
  }

  @PostMapping("/counts")
  public ResponseEntity<ApiResponse<CafeStockCountResponse>> count(
      @RequestBody SaveCafeStockCountRequest body, HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(countService.save(shopId(request), userId(request), body)));
  }

  @GetMapping("/counts")
  public ResponseEntity<ApiResponse<List<CafeStockCountResponse>>> counts(HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(countService.list(shopId(request), userId(request))));
  }

  @GetMapping("/counts/report")
  public ResponseEntity<ApiResponse<CafeStockReportResponse>> report(
      @RequestParam String from, @RequestParam String to, HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(countService.report(shopId(request), userId(request), from, to)));
  }

  private static String shopId(HttpServletRequest request) {
    return (String) request.getAttribute("shopId");
  }

  private static String userId(HttpServletRequest request) {
    return (String) request.getAttribute("userId");
  }
}
