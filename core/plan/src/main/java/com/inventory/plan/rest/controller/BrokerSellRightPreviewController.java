package com.inventory.plan.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.plan.rest.dto.response.BrokerSellRightPreviewResponse;
import com.inventory.plan.service.broker.BrokerSellRightPreviewService;
import com.inventory.user.api.BrokerSessions;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** A broker's worked examples for its own sell rights. BrokerAuthenticationInterceptor guards /api/v1/broker/**. */
@RestController
@RequestMapping("/api/v1/broker/me/sell-right-preview")
@Latency(module = "plan")
@RecordRequestRate(module = "plan")
@RecordStatusCodes(module = "plan")
public class BrokerSellRightPreviewController {

  @Autowired
  private BrokerSellRightPreviewService previewService;

  @GetMapping
  public ResponseEntity<ApiResponse<List<BrokerSellRightPreviewResponse>>> mine(HttpServletRequest http) {
    String brokerId = (String) http.getAttribute(BrokerSessions.BROKER_ID_ATTRIBUTE);
    return ResponseEntity.ok(ApiResponse.success(previewService.previewOwn(brokerId)));
  }
}
