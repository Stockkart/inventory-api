package com.inventory.user.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.user.api.AdminSessions;
import com.inventory.user.rest.dto.request.BrokerRejectRequest;
import com.inventory.user.rest.dto.response.BrokerBankChangeResponse;
import com.inventory.user.service.BrokerBankChangeService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Admin review of broker KYC changes (the bank-changes path is the older alias). Runs behind AdminAuthenticationInterceptor. */
@RestController
@RequestMapping({"/api/v1/admin/brokers/kyc-changes", "/api/v1/admin/brokers/bank-changes"})
@Latency(module = "user")
@RecordRequestRate(module = "user")
@RecordStatusCodes(module = "user")
public class BrokerAdminBankChangeController {

  @Autowired
  private BrokerBankChangeService bankChangeService;

  @GetMapping
  public ResponseEntity<ApiResponse<List<BrokerBankChangeResponse>>> list(
      @RequestParam(defaultValue = "PENDING") String status) {
    return ResponseEntity.ok(ApiResponse.success(bankChangeService.list(status)));
  }

  @PostMapping("/{id}/approve")
  public ResponseEntity<ApiResponse<BrokerBankChangeResponse>> approve(@PathVariable String id,
      HttpServletRequest http) {
    return ResponseEntity.ok(ApiResponse.success(bankChangeService.approve(adminId(http), id)));
  }

  @PostMapping("/{id}/reject")
  public ResponseEntity<ApiResponse<BrokerBankChangeResponse>> reject(@PathVariable String id,
      @RequestBody BrokerRejectRequest request, HttpServletRequest http) {
    return ResponseEntity.ok(ApiResponse.success(
        bankChangeService.reject(adminId(http), id, request == null ? null : request.getReason())));
  }

  private static String adminId(HttpServletRequest request) {
    return (String) request.getAttribute(AdminSessions.ADMIN_ID_ATTRIBUTE);
  }
}
