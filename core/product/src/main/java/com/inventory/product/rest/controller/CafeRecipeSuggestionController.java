package com.inventory.product.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.common.heavy.HeavyKind;
import com.inventory.common.heavy.HeavyRequest;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.product.rest.dto.request.CafeRecipeSuggestionActionRequest;
import com.inventory.product.rest.dto.response.CafeRecipeResponse;
import com.inventory.product.rest.dto.response.CafeRecipeSuggestionsResponse;
import com.inventory.product.service.vertical.CafeRecipeSuggestionService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Recipe amount suggestions and the owner's accept / ignore of one recipe line (owner, manager or
 * admin; checked in the service). shopId and userId come from request attributes.
 */
@RestController
@Latency(module = "product")
@RecordRequestRate(module = "product")
@RecordStatusCodes(module = "product")
@RequestMapping("/api/v1/cafe/recipes/suggestions")
public class CafeRecipeSuggestionController {

  private final CafeRecipeSuggestionService service;

  public CafeRecipeSuggestionController(CafeRecipeSuggestionService service) {
    this.service = service;
  }

  /** Reads 90 days of counts, sales and stock movements, like Restock. */
  @GetMapping
  @HeavyRequest(HeavyKind.ANALYTICS)
  public ResponseEntity<ApiResponse<CafeRecipeSuggestionsResponse>> list(HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(service.list(shopId(request), userId(request))));
  }

  /** Rebuilds the same list before writing one recipe line. */
  @PostMapping("/accept")
  @HeavyRequest(HeavyKind.ANALYTICS)
  public ResponseEntity<ApiResponse<CafeRecipeResponse>> accept(
      @RequestBody CafeRecipeSuggestionActionRequest body, HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(service.accept(shopId(request), userId(request), body)));
  }

  @PostMapping("/ignore")
  public ResponseEntity<ApiResponse<Void>> ignore(
      @RequestBody CafeRecipeSuggestionActionRequest body, HttpServletRequest request) {
    service.ignore(shopId(request), userId(request), body);
    return ResponseEntity.ok(ApiResponse.success(null));
  }

  private static String shopId(HttpServletRequest request) {
    return (String) request.getAttribute("shopId");
  }

  private static String userId(HttpServletRequest request) {
    return (String) request.getAttribute("userId");
  }
}
