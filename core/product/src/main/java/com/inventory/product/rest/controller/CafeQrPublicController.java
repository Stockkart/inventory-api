package com.inventory.product.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.common.util.ClientIps;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.product.assets.StoredAsset;
import com.inventory.product.rest.dto.request.CafeQrPlaceOrderRequest;
import com.inventory.product.rest.dto.request.CafeQrQuoteRequest;
import com.inventory.product.rest.dto.response.CafeQrVoucherResponse;
import com.inventory.product.rest.dto.response.CafeQrMenuResponse;
import com.inventory.product.rest.dto.response.CafeQrOrderResponse;
import com.inventory.product.rest.dto.response.CafeQrQuoteResponse;
import com.inventory.product.service.vertical.CafeQrOrderService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * A guest's phone, no login. The table's QR token starts a session; the session secret travels in
 * a header, never the URL, so it stays out of access logs. Listed as public in CorsConfig and
 * AuthenticationInterceptor (AGENTS X3).
 */
@RestController
@Latency(module = "product")
@RecordRequestRate(module = "product")
@RecordStatusCodes(module = "product")
@RequestMapping("/api/public/cafe")
public class CafeQrPublicController {

  static final String GROUP_SECRET = "X-Group-Secret";
  static final String IDEMPOTENCY_KEY = "Idempotency-Key";

  private final CafeQrOrderService service;

  public CafeQrPublicController(CafeQrOrderService service) {
    this.service = service;
  }

  @GetMapping("/t/{qrToken}/menu")
  public ResponseEntity<ApiResponse<CafeQrMenuResponse>> menu(
      @PathVariable String qrToken, HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(service.menu(qrToken, ClientIps.of(request))));
  }

  /** The API's price for one configured dish: portion, extras and quantity. Nothing is saved. */
  @PostMapping("/t/{qrToken}/quote")
  public ResponseEntity<ApiResponse<CafeQrQuoteResponse>> quote(
      @PathVariable String qrToken,
      @RequestBody CafeQrQuoteRequest body,
      HttpServletRequest request) {
    return ResponseEntity.ok(
        ApiResponse.success(service.quote(qrToken, body, ClientIps.of(request))));
  }

  /** What a voucher takes off the dishes picked. Nothing is saved or counted. */
  @PostMapping("/t/{qrToken}/voucher")
  public ResponseEntity<ApiResponse<CafeQrVoucherResponse>> voucher(
      @PathVariable String qrToken,
      @RequestBody CafeQrPlaceOrderRequest body,
      HttpServletRequest request) {
    return ResponseEntity.ok(
        ApiResponse.success(service.voucherPreview(qrToken, body, ClientIps.of(request))));
  }

  /** A dish photo. The file name is random and never reused, so it may be cached for good. */
  @GetMapping("/t/{qrToken}/photos/{file}")
  public ResponseEntity<byte[]> photo(
      @PathVariable String qrToken, @PathVariable String file, HttpServletRequest request) {
    StoredAsset photo = service.photo(qrToken, file, ClientIps.of(request));
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.parseMediaType(photo.contentType()));
    headers.setCacheControl("public, max-age=31536000, immutable");
    headers.set("X-Content-Type-Options", "nosniff");
    return ResponseEntity.ok().headers(headers).body(photo.bytes());
  }

  @PostMapping("/t/{qrToken}/orders")
  public ResponseEntity<ApiResponse<CafeQrOrderResponse>> firstOrder(
      @PathVariable String qrToken,
      @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String key,
      @RequestBody CafeQrPlaceOrderRequest body,
      HttpServletRequest request) {
    return ResponseEntity.ok(
        ApiResponse.success(service.placeFirstOrder(qrToken, key, body, ClientIps.of(request))));
  }

  @GetMapping("/g/orders")
  public ResponseEntity<ApiResponse<List<CafeQrOrderResponse>>> orders(
      @RequestHeader(value = GROUP_SECRET, required = false) String secret) {
    return ResponseEntity.ok(ApiResponse.success(service.listOrders(secret)));
  }

  @PostMapping("/g/orders")
  public ResponseEntity<ApiResponse<CafeQrOrderResponse>> reorder(
      @RequestHeader(value = GROUP_SECRET, required = false) String secret,
      @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String key,
      @RequestBody CafeQrPlaceOrderRequest body,
      HttpServletRequest request) {
    return ResponseEntity.ok(
        ApiResponse.success(service.placeOrder(secret, key, body, ClientIps.of(request))));
  }

  @PostMapping("/g/orders/{orderId}/paid-claim")
  public ResponseEntity<ApiResponse<CafeQrOrderResponse>> paidClaim(
      @RequestHeader(value = GROUP_SECRET, required = false) String secret,
      @PathVariable String orderId) {
    return ResponseEntity.ok(ApiResponse.success(service.paidClaim(secret, orderId)));
  }
}
