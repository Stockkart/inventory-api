package com.inventory.product.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.product.rest.dto.request.SaveCafeRecipeRequest;
import com.inventory.product.rest.dto.response.CafeRecipeListResponse;
import com.inventory.product.rest.dto.response.CafeRecipeResponse;
import com.inventory.product.service.vertical.CafeRecipeService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * A cafe's recipes (owner, manager or admin only, checked in the service). The target travels in
 * the body or a query parameter, never the path: it contains {@code : @ ~ =}. shopId and userId
 * come from request attributes.
 */
@RestController
@Latency(module = "product")
@RecordRequestRate(module = "product")
@RecordStatusCodes(module = "product")
@RequestMapping("/api/v1/cafe")
public class CafeRecipeController {

  private final CafeRecipeService cafeRecipeService;

  public CafeRecipeController(CafeRecipeService cafeRecipeService) {
    this.cafeRecipeService = cafeRecipeService;
  }

  @GetMapping("/recipes")
  public ResponseEntity<ApiResponse<CafeRecipeListResponse>> list(
      @RequestParam(defaultValue = "false") boolean missing, HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(cafeRecipeService.list(shopId(request), userId(request), missing)));
  }

  @PutMapping("/recipes")
  public ResponseEntity<ApiResponse<CafeRecipeResponse>> save(
      @RequestBody SaveCafeRecipeRequest body, HttpServletRequest request) {
    return ResponseEntity.ok(ApiResponse.success(cafeRecipeService.save(shopId(request), userId(request), body)));
  }

  @DeleteMapping("/recipes")
  public ResponseEntity<ApiResponse<Void>> delete(@RequestParam String target, HttpServletRequest request) {
    cafeRecipeService.delete(shopId(request), userId(request), target);
    return ResponseEntity.ok(ApiResponse.success(null));
  }

  private static String shopId(HttpServletRequest request) {
    return (String) request.getAttribute("shopId");
  }

  private static String userId(HttpServletRequest request) {
    return (String) request.getAttribute("userId");
  }
}
