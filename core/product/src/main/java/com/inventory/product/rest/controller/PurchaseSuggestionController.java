package com.inventory.product.rest.controller;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.dto.response.ApiResponse;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.heavy.HeavyKind;
import com.inventory.common.heavy.HeavyRequest;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.product.rest.dto.response.PurchaseSuggestionsResponse;
import com.inventory.product.service.PurchaseSuggestionService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The Restock page: how many of each product to order for the coming days. */
@RestController
@RequestMapping("/api/v1/inventory/purchase-suggestions")
@Latency(module = "product")
@RecordRequestRate(module = "product")
@RecordStatusCodes(module = "product")
public class PurchaseSuggestionController {

  private final PurchaseSuggestionService purchaseSuggestionService;

  public PurchaseSuggestionController(PurchaseSuggestionService purchaseSuggestionService) {
    this.purchaseSuggestionService = purchaseSuggestionService;
  }

  /**
   * Products that need ordering, most urgent first.
   *
   * @param days days of sales the order should cover: 1 to 90 (default 30)
   */
  @HeavyRequest(HeavyKind.ANALYTICS)
  @GetMapping
  public ResponseEntity<ApiResponse<PurchaseSuggestionsResponse>> suggestions(
      @RequestParam(required = false) Integer days, HttpServletRequest httpRequest) {
    String shopId = (String) httpRequest.getAttribute("shopId");
    if (!StringUtils.hasText(shopId)) {
      throw new AuthenticationException(ErrorCode.UNAUTHORIZED, "User not authenticated or shop not found");
    }
    return ResponseEntity.ok(ApiResponse.success(purchaseSuggestionService.suggestions(shopId, days)));
  }
}
