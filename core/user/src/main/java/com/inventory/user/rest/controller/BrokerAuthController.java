package com.inventory.user.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.common.util.ClientIps;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.user.mapper.BrokerMapper;
import com.inventory.user.rest.dto.request.AdminChangePasswordRequest;
import com.inventory.user.rest.dto.request.BrokerLoginRequest;
import com.inventory.user.rest.dto.response.BrokerLoginResponse;
import com.inventory.user.rest.dto.response.BrokerResponse;
import com.inventory.user.service.BrokerAuthService;
import com.inventory.user.service.BrokerAuthentication;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Broker sign-in. Everything except the public paths listed in BrokerAuthenticationInterceptor runs
 * behind that interceptor.
 */
@RestController
@RequestMapping("/api/v1/broker/auth")
@Latency(module = "user")
@RecordRequestRate(module = "user")
@RecordStatusCodes(module = "user")
public class BrokerAuthController {

  @Autowired
  private BrokerAuthService brokerAuthService;

  @PostMapping("/login")
  public ResponseEntity<ApiResponse<BrokerLoginResponse>> login(
      @RequestBody BrokerLoginRequest request, HttpServletRequest httpRequest) {
    return ResponseEntity.ok(ApiResponse.success(brokerAuthService.login(request, ClientIps.of(httpRequest))));
  }

  @PostMapping("/logout")
  public ResponseEntity<ApiResponse<Void>> logout(HttpServletRequest httpRequest) {
    brokerAuthService.logout(auth(httpRequest));
    return ResponseEntity.ok(ApiResponse.success(null));
  }

  @GetMapping("/me")
  public ResponseEntity<ApiResponse<BrokerResponse>> me(HttpServletRequest httpRequest) {
    return ResponseEntity.ok(ApiResponse.success(BrokerMapper.toResponse(auth(httpRequest).broker())));
  }

  @PostMapping("/change-password")
  public ResponseEntity<ApiResponse<BrokerResponse>> changePassword(
      @RequestBody AdminChangePasswordRequest request, HttpServletRequest httpRequest) {
    return ResponseEntity.ok(ApiResponse.success(brokerAuthService.changePassword(auth(httpRequest), request)));
  }

  /** The interceptor has already checked the token; this loads the broker and session behind it. */
  static BrokerAuthentication auth(BrokerAuthService service, HttpServletRequest request) {
    String header = request.getHeader("Authorization");
    return service.authenticate(header != null && header.startsWith("Bearer ") ? header.substring(7) : null);
  }

  private BrokerAuthentication auth(HttpServletRequest request) {
    return auth(brokerAuthService, request);
  }
}
