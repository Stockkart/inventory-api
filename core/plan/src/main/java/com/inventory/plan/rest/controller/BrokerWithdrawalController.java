package com.inventory.plan.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.plan.rest.dto.response.BrokerWithdrawalResponse;
import com.inventory.plan.service.broker.BrokerWithdrawalService;
import com.inventory.user.api.BrokerSessions;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** A broker's own withdrawals. BrokerAuthenticationInterceptor guards /api/v1/broker/** and sets the broker id. */
@RestController
@RequestMapping("/api/v1/broker/withdrawals")
@Latency(module = "plan")
@RecordRequestRate(module = "plan")
@RecordStatusCodes(module = "plan")
public class BrokerWithdrawalController {

  @Autowired
  private BrokerWithdrawalService withdrawalService;

  /** No body: the request is always the whole available balance. */
  @PostMapping
  public ResponseEntity<ApiResponse<BrokerWithdrawalResponse>> apply(HttpServletRequest http) {
    return ResponseEntity.ok(ApiResponse.success(withdrawalService.apply(brokerId(http))));
  }

  @GetMapping
  public ResponseEntity<ApiResponse<List<BrokerWithdrawalResponse>>> list(HttpServletRequest http) {
    return ResponseEntity.ok(ApiResponse.success(withdrawalService.list(brokerId(http))));
  }

  private static String brokerId(HttpServletRequest request) {
    return (String) request.getAttribute(BrokerSessions.BROKER_ID_ATTRIBUTE);
  }
}
