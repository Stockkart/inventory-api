package com.inventory.user.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.user.rest.dto.request.BrokerKycRequest;
import com.inventory.user.rest.dto.response.BrokerResponse;
import com.inventory.user.service.BrokerAuthService;
import com.inventory.user.service.BrokerKycService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/broker/me")
@Latency(module = "user")
@RecordRequestRate(module = "user")
@RecordStatusCodes(module = "user")
public class BrokerProfileController {

  @Autowired
  private BrokerAuthService brokerAuthService;

  @Autowired
  private BrokerKycService brokerKycService;

  @PutMapping("/kyc")
  public ResponseEntity<ApiResponse<BrokerResponse>> submitKyc(
      @RequestBody BrokerKycRequest request, HttpServletRequest httpRequest) {
    return ResponseEntity.ok(ApiResponse.success(
        brokerKycService.submit(BrokerAuthController.auth(brokerAuthService, httpRequest), request)));
  }
}
