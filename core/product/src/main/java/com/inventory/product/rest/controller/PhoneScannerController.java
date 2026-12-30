package com.inventory.product.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.product.rest.dto.request.CreatePhoneScannerSessionRequest;
import com.inventory.product.rest.dto.response.PhoneScannerPairingResponse;
import com.inventory.product.rest.dto.response.PhoneScannerScansResponse;
import com.inventory.product.service.PhoneScannerService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The computer's side of the phone scanner (Scan & Sell, signed in). The phone's side is {@link
 * PhoneScannerPublicController}. Sessions are scoped to the request's shop.
 */
@RestController
@Latency(module = "product")
@RecordRequestRate(module = "product")
@RecordStatusCodes(module = "product")
@RequestMapping("/api/v1/phone-scanner/sessions")
public class PhoneScannerController {

  private final PhoneScannerService service;

  public PhoneScannerController(PhoneScannerService service) {
    this.service = service;
  }

  @PostMapping
  public ResponseEntity<ApiResponse<PhoneScannerPairingResponse>> create(
      @RequestBody(required = false) CreatePhoneScannerSessionRequest body,
      HttpServletRequest request) {
    String replaces = body == null ? null : body.replacesSessionId();
    return ResponseEntity.ok(
        ApiResponse.success(service.createSession(shopId(request), userId(request), replaces)));
  }

  /** A new QR and code for the same session: "Pair another phone", or the old code ran out. */
  @PostMapping("/{sessionId}/pairing")
  public ResponseEntity<ApiResponse<PhoneScannerPairingResponse>> newPairing(
      @PathVariable String sessionId, HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(service.newPairing(shopId(request), sessionId)));
  }

  @GetMapping("/{sessionId}/scans")
  public ResponseEntity<ApiResponse<PhoneScannerScansResponse>> scans(
      @PathVariable String sessionId,
      @RequestParam(value = "after", defaultValue = "0") long after,
      HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(service.scans(shopId(request), sessionId, after)));
  }

  @DeleteMapping("/{sessionId}")
  public ResponseEntity<ApiResponse<String>> end(
      @PathVariable String sessionId, HttpServletRequest request) {
    service.endSession(shopId(request), sessionId);
    return ResponseEntity.ok(ApiResponse.success("Phone disconnected"));
  }

  private static String shopId(HttpServletRequest request) {
    return (String) request.getAttribute("shopId");
  }

  private static String userId(HttpServletRequest request) {
    return (String) request.getAttribute("userId");
  }
}
