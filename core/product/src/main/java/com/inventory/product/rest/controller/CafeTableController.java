package com.inventory.product.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.common.entitlement.PlanFeature;
import com.inventory.common.entitlement.RequiresEntitlement;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.product.rest.dto.request.CafeQrSettingsRequest;
import com.inventory.product.rest.dto.request.CafeTableRequest;
import com.inventory.product.rest.dto.response.CafeQrSettingsResponse;
import com.inventory.product.rest.dto.response.CafeTableBoardResponse;
import com.inventory.product.rest.dto.response.CafeTableResponse;
import com.inventory.product.service.vertical.CafeTableBoard;
import com.inventory.product.service.vertical.CafeTableService;
import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.user.api.ShopPermissions;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * A cafe's tables and QR ordering settings, for the signed-in owner and cashiers. Settings, delete and QR regenerate are owner-only. The guest side
 * (no login) is a separate controller. shopId and userId come from request attributes, never the
 * body.
 */
@RestController
@Latency(module = "product")
@RecordRequestRate(module = "product")
@RecordStatusCodes(module = "product")
@RequestMapping("/api/v1/cafe")
@RequiresEntitlement(PlanFeature.CAFE_QR_ORDERING)
public class CafeTableController {

  private final CafeTableService cafeTableService;
  private final CafeTableBoard cafeTableBoard;
  private final ShopPermissions shopPermissions;

  public CafeTableController(
      CafeTableService cafeTableService, CafeTableBoard cafeTableBoard, ShopPermissions shopPermissions) {
    this.cafeTableService = cafeTableService;
    this.cafeTableBoard = cafeTableBoard;
    this.shopPermissions = shopPermissions;
  }

  @GetMapping("/tables")
  public ResponseEntity<ApiResponse<List<CafeTableResponse>>> list(HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(cafeTableService.list(shopId(request))));
  }

  /** The Dine In grid; every open screen asks for it every few seconds. */
  @GetMapping("/tables/board")
  public ResponseEntity<ApiResponse<CafeTableBoardResponse>> board(HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(cafeTableBoard.board(shopId(request))));
  }

  @PostMapping("/tables")
  public ResponseEntity<ApiResponse<CafeTableResponse>> create(
      @RequestBody CafeTableRequest body, HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(cafeTableService.create(shopId(request), body)));
  }

  @PatchMapping("/tables/{tableId}")
  public ResponseEntity<ApiResponse<CafeTableResponse>> update(
      @PathVariable String tableId,
      @RequestBody CafeTableRequest body,
      HttpServletRequest request) {
    return ResponseEntity.ok(
        ApiResponse.success(cafeTableService.update(shopId(request), tableId, body)));
  }

  @PostMapping("/tables/{tableId}/qr/regenerate")
  public ResponseEntity<ApiResponse<CafeTableResponse>> regenerateQr(
      @PathVariable String tableId, HttpServletRequest request) {
    requireOwner(request);
    return ResponseEntity.ok(
        ApiResponse.success(cafeTableService.regenerateQr(shopId(request), tableId)));
  }

  /** The shop's table-less QR (cafe Shop QR); made on first use. */
  @GetMapping("/shop-qr")
  public ResponseEntity<ApiResponse<CafeTableResponse>> shopQr(HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(cafeTableService.shopQr(shopId(request))));
  }

  @PostMapping("/shop-qr/regenerate")
  public ResponseEntity<ApiResponse<CafeTableResponse>> regenerateShopQr(HttpServletRequest request) {
    requireOwner(request);
    return ResponseEntity.ok(ApiResponse.success(cafeTableService.regenerateShopQr(shopId(request))));
  }

  @DeleteMapping("/tables/{tableId}")
  public ResponseEntity<ApiResponse<Void>> delete(
      @PathVariable String tableId, HttpServletRequest request) {
    requireOwner(request);
    cafeTableService.delete(shopId(request), tableId);
    return ResponseEntity.ok(ApiResponse.success(null));
  }

  @GetMapping("/qr-settings")
  public ResponseEntity<ApiResponse<CafeQrSettingsResponse>> getSettings(
      HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(cafeTableService.getSettings(shopId(request))));
  }

  @PutMapping("/qr-settings")
  public ResponseEntity<ApiResponse<CafeQrSettingsResponse>> saveSettings(
      @RequestBody CafeQrSettingsRequest body, HttpServletRequest request) {
    requireOwner(request);
    return ResponseEntity.ok(
        ApiResponse.success(cafeTableService.saveSettings(shopId(request), userId(request), body)));
  }

  private static String shopId(HttpServletRequest request) {
    return (String) request.getAttribute("shopId");
  }

  private static String userId(HttpServletRequest request) {
    return (String) request.getAttribute("userId");
  }

  private void requireOwner(HttpServletRequest request) {
    if (!shopPermissions.hasOwnerAccess(shopId(request), userId(request))) {
      throw new BaseException(ErrorCode.ACCESS_DENIED, "Only the shop owner can change this");
    }
  }
}
