package com.inventory.plan.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.plan.rest.dto.response.BrokerPoolPreviewResponse;
import com.inventory.plan.service.broker.BrokerPoolPreviewService;
import com.inventory.user.api.PoolRule;
import java.math.BigDecimal;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Admins only (AdminAuthenticationInterceptor guards /api/v1/admin/**). Read-only: saves nothing. */
@RestController
@RequestMapping("/api/v1/admin/broker-pool-preview")
@Latency(module = "plan")
@RecordRequestRate(module = "plan")
@RecordStatusCodes(module = "plan")
public class BrokerAdminPoolPreviewController {

  @Autowired
  private BrokerPoolPreviewService previewService;

  @GetMapping
  public ResponseEntity<ApiResponse<BrokerPoolPreviewResponse>> preview(@RequestParam String planCode,
      @RequestParam BigDecimal marginPct, @RequestParam BigDecimal paymentBonusPct,
      @RequestParam BigDecimal trainingBonusPct, @RequestParam(required = false) BigDecimal shopPays) {
    return ResponseEntity.ok(ApiResponse.success(
        previewService.preview(planCode, new PoolRule(marginPct, paymentBonusPct, trainingBonusPct), shopPays)));
  }
}
