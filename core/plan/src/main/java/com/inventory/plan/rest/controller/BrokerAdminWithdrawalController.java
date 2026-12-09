package com.inventory.plan.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.plan.rest.dto.request.AdminReasonRequest;
import com.inventory.plan.rest.dto.request.BrokerWithdrawalPayRequest;
import com.inventory.plan.rest.dto.response.BrokerBankRevealResponse;
import com.inventory.plan.rest.dto.response.BrokerWithdrawalResponse;
import com.inventory.plan.service.broker.BrokerWithdrawalAdminService;
import com.inventory.user.api.AdminSessions;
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

/** Admins only: AdminAuthenticationInterceptor guards /api/v1/admin/**; a broker session is refused there. */
@RestController
@RequestMapping("/api/v1/admin/broker-withdrawals")
@Latency(module = "plan")
@RecordRequestRate(module = "plan")
@RecordStatusCodes(module = "plan")
public class BrokerAdminWithdrawalController {

  @Autowired
  private BrokerWithdrawalAdminService adminService;

  @GetMapping
  public ResponseEntity<ApiResponse<List<BrokerWithdrawalResponse>>> list(
      @RequestParam(required = false) String status) {
    return ResponseEntity.ok(ApiResponse.success(adminService.list(status)));
  }

  @PostMapping("/{id}/pay")
  public ResponseEntity<ApiResponse<BrokerWithdrawalResponse>> pay(@PathVariable String id,
      @RequestBody BrokerWithdrawalPayRequest request, HttpServletRequest http) {
    return ResponseEntity.ok(ApiResponse.success(adminService.pay(adminId(http), id, request)));
  }

  @PostMapping("/{id}/reject")
  public ResponseEntity<ApiResponse<BrokerWithdrawalResponse>> reject(@PathVariable String id,
      @RequestBody AdminReasonRequest request, HttpServletRequest http) {
    return ResponseEntity.ok(ApiResponse.success(
        adminService.reject(adminId(http), id, request == null ? null : request.getReason())));
  }

  @PostMapping("/{id}/reveal-bank")
  public ResponseEntity<ApiResponse<BrokerBankRevealResponse>> revealBank(@PathVariable String id,
      HttpServletRequest http) {
    return ResponseEntity.ok(ApiResponse.success(adminService.revealBank(adminId(http), id)));
  }

  private static String adminId(HttpServletRequest request) {
    return (String) request.getAttribute(AdminSessions.ADMIN_ID_ATTRIBUTE);
  }
}
