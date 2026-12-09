package com.inventory.plan.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.plan.rest.dto.response.BrokerBalanceResponse;
import com.inventory.plan.rest.dto.response.BrokerEarningResponse;
import com.inventory.plan.service.broker.BrokerLedgerQueryService;
import com.inventory.user.api.BrokerSessions;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** A broker's own balance and earnings. BrokerAuthenticationInterceptor guards /api/v1/broker/** and sets the broker id. */
@RestController
@RequestMapping("/api/v1/broker")
@Latency(module = "plan")
@RecordRequestRate(module = "plan")
@RecordStatusCodes(module = "plan")
public class BrokerEarningsController {

  @Autowired
  private BrokerLedgerQueryService queryService;

  @GetMapping("/balance")
  public ResponseEntity<ApiResponse<BrokerBalanceResponse>> balance(HttpServletRequest http) {
    return ResponseEntity.ok(ApiResponse.success(queryService.balance(brokerId(http))));
  }

  @GetMapping("/earnings")
  public ResponseEntity<ApiResponse<List<BrokerEarningResponse>>> earnings(
      @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
      HttpServletRequest http) {
    return ResponseEntity.ok(ApiResponse.success(queryService.earnings(brokerId(http), page, size)));
  }

  private static String brokerId(HttpServletRequest request) {
    return (String) request.getAttribute(BrokerSessions.BROKER_ID_ATTRIBUTE);
  }
}
