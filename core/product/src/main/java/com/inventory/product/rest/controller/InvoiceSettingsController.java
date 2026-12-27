package com.inventory.product.rest.controller;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.dto.response.ApiResponse;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.heavy.HeavyKind;
import com.inventory.common.heavy.HeavyRequest;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.product.assets.StoredAsset;
import com.inventory.product.rest.dto.request.PreviewInvoiceSettingsRequest;
import com.inventory.product.rest.dto.request.UpdateInvoiceSettingsRequest;
import com.inventory.product.rest.dto.response.InvoiceSettingsResponse;
import com.inventory.product.service.InvoiceSettingsService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/shops/active-shop/invoice-settings")
@Latency(module = "product")
@RecordRequestRate(module = "product")
@RecordStatusCodes(module = "product")
@Slf4j
public class InvoiceSettingsController {

  @Autowired
  private InvoiceSettingsService invoiceSettingsService;

  @GetMapping
  public ResponseEntity<ApiResponse<InvoiceSettingsResponse>> getSettings(
      HttpServletRequest httpRequest) {
    String userId = requireUserId(httpRequest);
    String shopId = requireShopId(httpRequest);
    return ResponseEntity.ok(
        ApiResponse.success(invoiceSettingsService.getSettings(shopId, userId)));
  }

  @PutMapping
  public ResponseEntity<ApiResponse<InvoiceSettingsResponse>> updateSettings(
      @RequestBody UpdateInvoiceSettingsRequest request, HttpServletRequest httpRequest) {
    String userId = requireUserId(httpRequest);
    String shopId = requireShopId(httpRequest);
    return ResponseEntity.ok(
        ApiResponse.success(invoiceSettingsService.updateSettings(shopId, userId, request)));
  }

  @PostMapping(value = "/preview", produces = MediaType.TEXT_HTML_VALUE)
  public ResponseEntity<String> preview(
      @RequestBody(required = false) PreviewInvoiceSettingsRequest request,
      HttpServletRequest httpRequest) {
    String userId = requireUserId(httpRequest);
    String shopId = requireShopId(httpRequest);
    log.info("Generating invoice settings HTML preview for shop: {}", shopId);

    String html = invoiceSettingsService.previewHtml(shopId, userId, request);

    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(new MediaType("text", "html", java.nio.charset.StandardCharsets.UTF_8));
    // no-transform stops Cloudflare hiding the addresses; the preview frame cannot run its decoder.
    headers.setCacheControl("no-store, no-transform");

    return ResponseEntity.ok().headers(headers).body(html);
  }

  /**
   * Uploads the shop's logo, signature or watermark ({@code multipart/form-data}, part
   * {@code file}; PNG or JPEG, at most 2 MB). Owner, admin or manager only. Heavy: a large picture
   * is decoded in memory, so uploads take turns with the imports.
   */
  @HeavyRequest(HeavyKind.IMPORT)
  @PutMapping(value = "/branding/{kind}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public ResponseEntity<ApiResponse<InvoiceSettingsResponse>> uploadBrandingImage(
      @PathVariable("kind") String kind,
      @RequestParam(value = "file", required = false) MultipartFile file,
      HttpServletRequest httpRequest) {
    String userId = requireUserId(httpRequest);
    String shopId = requireShopId(httpRequest);
    return ResponseEntity.ok(
        ApiResponse.success(
            invoiceSettingsService.uploadBrandingImage(shopId, userId, kind, file)));
  }

  /** Removes the shop's logo, signature or watermark. Owner, admin or manager only. */
  @DeleteMapping("/branding/{kind}")
  public ResponseEntity<ApiResponse<InvoiceSettingsResponse>> deleteBrandingImage(
      @PathVariable("kind") String kind, HttpServletRequest httpRequest) {
    String userId = requireUserId(httpRequest);
    String shopId = requireShopId(httpRequest);
    return ResponseEntity.ok(
        ApiResponse.success(invoiceSettingsService.deleteBrandingImage(shopId, userId, kind)));
  }

  /**
   * The stored image, for any member of the shop. Never cached by a shared cache and never
   * sniffed: the type is the one the server wrote ({@code image/png} or {@code image/jpeg}).
   */
  @GetMapping("/branding/{kind}")
  public ResponseEntity<byte[]> getBrandingImage(
      @PathVariable("kind") String kind, HttpServletRequest httpRequest) {
    String userId = requireUserId(httpRequest);
    String shopId = requireShopId(httpRequest);
    StoredAsset image = invoiceSettingsService.getBrandingImage(shopId, userId, kind);

    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.parseMediaType(image.contentType()));
    headers.setCacheControl("private, no-store");
    headers.set("X-Content-Type-Options", "nosniff");
    return ResponseEntity.ok().headers(headers).body(image.bytes());
  }

  private static String requireUserId(HttpServletRequest request) {
    String userId = (String) request.getAttribute("userId");
    if (!StringUtils.hasText(userId)) {
      throw new AuthenticationException(ErrorCode.UNAUTHORIZED, "User not authenticated");
    }
    return userId;
  }

  private static String requireShopId(HttpServletRequest request) {
    String shopId = (String) request.getAttribute("shopId");
    if (!StringUtils.hasText(shopId)) {
      throw new AuthenticationException(ErrorCode.UNAUTHORIZED, "Shop context is required");
    }
    return shopId;
  }
}
