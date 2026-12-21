package com.inventory.product.rest.controller;

import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.entitlement.RequiresEntitlement;
import com.inventory.common.constants.ErrorCode;
import com.inventory.common.dto.response.ApiResponse;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.product.rest.dto.request.AttachBarcodeRequest;
import com.inventory.product.rest.dto.request.BarcodeLabelsRequest;
import com.inventory.product.rest.dto.request.DeleteBarcodesRequest;
import com.inventory.product.rest.dto.request.GenerateBarcodesRequest;
import com.inventory.product.rest.dto.response.BarcodeDeleteRequestResponse;
import com.inventory.product.rest.dto.response.BarcodeLabelsResponse;
import com.inventory.product.rest.dto.response.BarcodePoolListResponse;
import com.inventory.product.rest.dto.response.DeleteBarcodesResponse;
import com.inventory.product.rest.dto.response.GenerateBarcodesResponse;
import com.inventory.product.service.BarcodeService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/barcodes")
@Latency(module = "product")
@RecordRequestRate(module = "product")
@RecordStatusCodes(module = "product")
@Slf4j
@RequiresEntitlement(PlanFeature.BARCODE_GENERATOR)
public class BarcodeController {

  @Autowired
  private BarcodeService barcodeService;

  @PostMapping("/generate")
  public ResponseEntity<ApiResponse<GenerateBarcodesResponse>> generate(
      @RequestBody(required = false) GenerateBarcodesRequest request,
      HttpServletRequest httpRequest) {
    String shopId = requireShopId(httpRequest);
    return ResponseEntity.ok(ApiResponse.success(barcodeService.generate(request, shopId)));
  }

  @GetMapping
  public ResponseEntity<ApiResponse<BarcodePoolListResponse>> list(
      @RequestParam(value = "status", required = false) String status,
      @RequestParam(value = "source", required = false) String source,
      @RequestParam(value = "q", required = false) String q,
      @RequestParam(value = "limit", required = false) Integer limit,
      HttpServletRequest httpRequest) {
    String shopId = requireShopId(httpRequest);
    return ResponseEntity.ok(
        ApiResponse.success(barcodeService.list(shopId, status, source, q, limit)));
  }

  /** Owner only: permanently deletes UNUSED codes (POST: the web client's DELETE has no body). */
  @PostMapping("/delete")
  public ResponseEntity<ApiResponse<DeleteBarcodesResponse>> delete(
      @RequestBody DeleteBarcodesRequest request, HttpServletRequest httpRequest) {
    String shopId = requireShopId(httpRequest);
    return ResponseEntity.ok(ApiResponse.success(
        barcodeService.deleteUnused(request.getCodes(), shopId, userId(httpRequest))));
  }

  /** Anyone in the shop: asks the owner to delete UNUSED codes. */
  @PostMapping("/delete-requests")
  public ResponseEntity<ApiResponse<BarcodeDeleteRequestResponse>> requestDelete(
      @RequestBody DeleteBarcodesRequest request, HttpServletRequest httpRequest) {
    String shopId = requireShopId(httpRequest);
    return ResponseEntity.ok(ApiResponse.success(
        barcodeService.requestDelete(request.getCodes(), shopId, userId(httpRequest))));
  }

  /** Owner only: turns down delete requests; the codes stay UNUSED. */
  @PostMapping("/delete-requests/reject")
  public ResponseEntity<ApiResponse<BarcodeDeleteRequestResponse>> rejectDeleteRequests(
      @RequestBody DeleteBarcodesRequest request, HttpServletRequest httpRequest) {
    String shopId = requireShopId(httpRequest);
    return ResponseEntity.ok(ApiResponse.success(
        barcodeService.rejectDeleteRequests(request.getCodes(), shopId, userId(httpRequest))));
  }

  @PostMapping("/{code}/attach")
  public ResponseEntity<ApiResponse<GenerateBarcodesResponse.BarcodePoolItemDto>> attach(
      @PathVariable String code,
      @RequestBody AttachBarcodeRequest request,
      HttpServletRequest httpRequest) {
    String shopId = requireShopId(httpRequest);
    return ResponseEntity.ok(ApiResponse.success(barcodeService.attach(code, request, shopId)));
  }

  @PostMapping("/labels")
  public ResponseEntity<ApiResponse<BarcodeLabelsResponse>> labels(
      @RequestBody BarcodeLabelsRequest request,
      HttpServletRequest httpRequest) {
    String shopId = requireShopId(httpRequest);
    return ResponseEntity.ok(ApiResponse.success(barcodeService.labels(request, shopId)));
  }

  private static String userId(HttpServletRequest httpRequest) {
    return (String) httpRequest.getAttribute("userId");
  }

  private String requireShopId(HttpServletRequest httpRequest) {
    String shopId = (String) httpRequest.getAttribute("shopId");
    if (StringUtils.isEmpty(shopId)) {
      throw new AuthenticationException(
          ErrorCode.UNAUTHORIZED, "Unauthorized access to shop barcodes");
    }
    return shopId;
  }
}
