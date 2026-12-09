package com.inventory.plan.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.plan.rest.dto.request.AdminReasonRequest;
import com.inventory.plan.rest.dto.response.BrokerReviewResponse;
import com.inventory.plan.service.broker.BrokerTrainingService;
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
@RequestMapping("/api/v1/admin/broker-training")
@Latency(module = "plan")
@RecordRequestRate(module = "plan")
@RecordStatusCodes(module = "plan")
public class BrokerAdminTrainingController {

  @Autowired
  private BrokerTrainingService trainingService;

  /** Only PENDING exists: orders whose training bonus still waits for sign-off. */
  @GetMapping
  public ResponseEntity<ApiResponse<List<BrokerReviewResponse>>> list(
      @RequestParam(defaultValue = "PENDING") String status) {
    return ResponseEntity.ok(ApiResponse.success(trainingService.pending()));
  }

  /** The reason is an optional note when confirming. */
  @PostMapping("/{orderId}/confirm")
  public ResponseEntity<ApiResponse<Void>> confirm(@PathVariable String orderId,
      @RequestBody(required = false) AdminReasonRequest request, HttpServletRequest http) {
    trainingService.confirm(adminId(http), orderId, request == null ? null : request.getReason());
    return ResponseEntity.ok(ApiResponse.success(null));
  }

  @PostMapping("/{orderId}/forfeit")
  public ResponseEntity<ApiResponse<Void>> forfeit(@PathVariable String orderId,
      @RequestBody AdminReasonRequest request, HttpServletRequest http) {
    trainingService.forfeit(adminId(http), orderId, request == null ? null : request.getReason());
    return ResponseEntity.ok(ApiResponse.success(null));
  }

  private static String adminId(HttpServletRequest request) {
    return (String) request.getAttribute(AdminSessions.ADMIN_ID_ATTRIBUTE);
  }
}
