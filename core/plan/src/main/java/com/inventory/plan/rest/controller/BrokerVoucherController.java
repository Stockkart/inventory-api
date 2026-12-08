package com.inventory.plan.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.common.exception.ValidationException;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.plan.rest.dto.request.BrokerVoucherActiveRequest;
import com.inventory.plan.rest.dto.request.BrokerVoucherCreateRequest;
import com.inventory.plan.rest.dto.request.PlanVoucherPreviewRequest;
import com.inventory.plan.rest.dto.response.BrokerVoucherPreviewResponse;
import com.inventory.plan.rest.dto.response.BrokerVoucherResponse;
import com.inventory.plan.service.voucher.BrokerVoucherService;
import com.inventory.user.api.BrokerSessions;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** A broker's own plan vouchers. BrokerAuthenticationInterceptor guards /api/v1/broker/** and sets the broker id. */
@RestController
@RequestMapping("/api/v1/broker/vouchers")
@Latency(module = "plan")
@RecordRequestRate(module = "plan")
@RecordStatusCodes(module = "plan")
public class BrokerVoucherController {

  @Autowired
  private BrokerVoucherService brokerVoucherService;

  @GetMapping
  public ResponseEntity<ApiResponse<List<BrokerVoucherResponse>>> list(HttpServletRequest http) {
    return ok(brokerVoucherService.list(brokerId(http)));
  }

  @PostMapping
  public ResponseEntity<ApiResponse<BrokerVoucherResponse>> create(
      @RequestBody BrokerVoucherCreateRequest request, HttpServletRequest http) {
    return ok(brokerVoucherService.create(brokerId(http), request));
  }

  @PostMapping("/preview")
  public ResponseEntity<ApiResponse<BrokerVoucherPreviewResponse>> preview(
      @RequestBody PlanVoucherPreviewRequest request, HttpServletRequest http) {
    return ok(brokerVoucherService.preview(brokerId(http), request));
  }

  @PutMapping("/{id}/active")
  public ResponseEntity<ApiResponse<Void>> setActive(
      @PathVariable String id, @RequestBody BrokerVoucherActiveRequest request, HttpServletRequest http) {
    if (request == null || request.getActive() == null) {
      throw new ValidationException("active is required");
    }
    brokerVoucherService.setActive(brokerId(http), id, request.getActive());
    return ok(null);
  }

  private static String brokerId(HttpServletRequest request) {
    return (String) request.getAttribute(BrokerSessions.BROKER_ID_ATTRIBUTE);
  }

  private static <T> ResponseEntity<ApiResponse<T>> ok(T body) {
    return ResponseEntity.ok(ApiResponse.success(body));
  }
}
