package com.inventory.analytics.rest.controller;


import com.inventory.common.heavy.HeavyKind;
import com.inventory.common.heavy.HeavyRequest;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.common.constants.ErrorCode;
import com.inventory.common.dto.response.ApiResponse;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.analytics.rest.dto.response.ProductAnalyticsResponse;
import com.inventory.analytics.service.ProductAnalyticsService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

@RestController
@RequestMapping("/api/v1/analytics/products")
@Slf4j
@Latency(module = "analytics")
@RecordRequestRate(module = "analytics")
@RecordStatusCodes(module = "analytics")
public class ProductAnalyticsController {

  @Autowired
  private ProductAnalyticsService productAnalyticsService;

  /**
   * Product analytics: top products, or one product's buyers, repeat split and trend.
   *
   * Query Parameters:
   * - startDate / endDate: ISO 8601 (optional, default last 30 days)
   * - productId: product to drill into (optional)
   * - timeSeries: day, week or month (optional, default day; with productId)
   * - topN: products ranked without productId (optional, default 7; the rest roll into "Other")
   */
  @HeavyRequest(HeavyKind.ANALYTICS)
  @GetMapping
  public ResponseEntity<ApiResponse<ProductAnalyticsResponse>> getProductAnalytics(
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant startDate,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant endDate,
      @RequestParam(required = false) String productId,
      @RequestParam(required = false) String timeSeries,
      @RequestParam(required = false) Integer topN,
      HttpServletRequest httpRequest) {

    String shopId = (String) httpRequest.getAttribute("shopId");

    if (!StringUtils.hasText(shopId)) {
      throw new AuthenticationException(
          ErrorCode.UNAUTHORIZED,
          "Unauthorized access to shop analytics");
    }

    ProductAnalyticsResponse response =
        productAnalyticsService.getProductAnalytics(shopId, startDate, endDate, productId, timeSeries, topN);
    return ResponseEntity.ok(ApiResponse.success(response));
  }
}
