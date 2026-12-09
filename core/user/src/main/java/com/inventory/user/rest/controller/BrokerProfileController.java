package com.inventory.user.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.user.rest.dto.request.BankDetailsRequest;
import com.inventory.user.rest.dto.request.BrokerKycRequest;
import com.inventory.user.rest.dto.request.KycChangeRequest;
import com.inventory.user.rest.dto.response.BrokerBankChangeResponse;
import com.inventory.user.service.BrokerBankChangeService;
import com.inventory.user.rest.dto.response.BrokerResponse;
import com.inventory.user.service.BrokerAuthService;
import com.inventory.user.service.BrokerKycService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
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

  @Autowired
  private BrokerBankChangeService brokerBankChangeService;

  /** New bank details; an admin must approve before they replace the live ones. */
  @PutMapping("/bank")
  public ResponseEntity<ApiResponse<BrokerBankChangeResponse>> changeBank(
      @RequestBody BankDetailsRequest request, HttpServletRequest httpRequest) {
    return ResponseEntity.ok(ApiResponse.success(
        brokerBankChangeService.submit(BrokerAuthController.auth(brokerAuthService, httpRequest), request)));
  }

  /** The pending bank change, or null data when there is none. */
  @GetMapping("/bank")
  public ResponseEntity<ApiResponse<BrokerBankChangeResponse>> pendingBank(HttpServletRequest httpRequest) {
    return ResponseEntity.ok(ApiResponse.success(brokerBankChangeService
        .pendingOf(BrokerAuthController.auth(brokerAuthService, httpRequest)).orElse(null)));
  }

  /** A change to submitted KYC details (address, qualification, Aadhaar, bank); an admin must approve. */
  @PutMapping("/kyc-change")
  public ResponseEntity<ApiResponse<BrokerBankChangeResponse>> changeKyc(
      @RequestBody KycChangeRequest request, HttpServletRequest httpRequest) {
    return ResponseEntity.ok(ApiResponse.success(
        brokerBankChangeService.submit(BrokerAuthController.auth(brokerAuthService, httpRequest), request)));
  }

  /** The pending KYC change, or null data when there is none. */
  @GetMapping("/kyc-change")
  public ResponseEntity<ApiResponse<BrokerBankChangeResponse>> pendingKycChange(HttpServletRequest httpRequest) {
    return pendingBank(httpRequest);
  }

  @PutMapping("/kyc")
  public ResponseEntity<ApiResponse<BrokerResponse>> submitKyc(
      @RequestBody BrokerKycRequest request, HttpServletRequest httpRequest) {
    return ResponseEntity.ok(ApiResponse.success(
        brokerKycService.submit(BrokerAuthController.auth(brokerAuthService, httpRequest), request)));
  }
}
