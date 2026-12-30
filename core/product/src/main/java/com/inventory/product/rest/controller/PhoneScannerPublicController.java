package com.inventory.product.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.common.util.ClientIps;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.product.rest.dto.request.AddPhoneScanRequest;
import com.inventory.product.rest.dto.request.ClaimPhoneScannerRequest;
import com.inventory.product.rest.dto.response.PhoneScanResultResponse;
import com.inventory.product.rest.dto.response.PhoneScannerClaimResponse;
import com.inventory.product.rest.dto.response.PhoneScannerStatusResponse;
import com.inventory.product.service.PhoneScannerService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The phone's side of the phone scanner: no login. Public because it sits under {@code /m/**},
 * which AuthenticationInterceptor and CorsConfig already leave out of the Bearer chain (AGENTS
 * X3). The phone proves itself with its session token in {@value #TOKEN_HEADER}, never in the
 * URL, so it stays out of access logs; it can only send barcodes and read its own status.
 */
@RestController
@Latency(module = "product")
@RecordRequestRate(module = "product")
@RecordStatusCodes(module = "product")
@RequestMapping("/m/scan")
public class PhoneScannerPublicController {

  static final String TOKEN_HEADER = "X-Scanner-Token";

  private final PhoneScannerService service;

  public PhoneScannerPublicController(PhoneScannerService service) {
    this.service = service;
  }

  @PostMapping("/claim")
  public ResponseEntity<ApiResponse<PhoneScannerClaimResponse>> claim(
      @RequestBody(required = false) ClaimPhoneScannerRequest body, HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(service.claim(body, ClientIps.of(request))));
  }

  @PostMapping("/scans")
  public ResponseEntity<ApiResponse<PhoneScanResultResponse>> scan(
      @RequestHeader(value = TOKEN_HEADER, required = false) String token,
      @RequestBody(required = false) AddPhoneScanRequest body) {
    return ResponseEntity.ok(
        ApiResponse.success(service.addScan(token, body == null ? null : body.barcode())));
  }

  @GetMapping("/status")
  public ResponseEntity<ApiResponse<PhoneScannerStatusResponse>> status(
      @RequestHeader(value = TOKEN_HEADER, required = false) String token) {
    return ResponseEntity.ok(ApiResponse.success(service.status(token)));
  }
}
