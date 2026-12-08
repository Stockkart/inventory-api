package com.inventory.user.rest.controller;

import com.inventory.common.dto.response.ApiResponse;
import com.inventory.common.util.ClientIps;
import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.user.mapper.BrokerMapper;
import com.inventory.user.rest.dto.request.AcceptInviteRequest;
import com.inventory.user.rest.dto.request.AdminChangePasswordRequest;
import com.inventory.user.rest.dto.request.AdminResetPasswordRequest;
import com.inventory.user.rest.dto.request.BrokerForgotPasswordRequest;
import com.inventory.user.rest.dto.request.BrokerLoginRequest;
import com.inventory.user.rest.dto.response.BrokerLoginResponse;
import com.inventory.user.rest.dto.response.BrokerResponse;
import com.inventory.user.service.BrokerAuthService;
import com.inventory.user.service.BrokerAuthentication;
import com.inventory.user.service.BrokerInviteService;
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

  @Autowired
  private BrokerInviteService brokerInviteService;

  @PostMapping("/login")
  public ResponseEntity<ApiResponse<BrokerLoginResponse>> login(
      @RequestBody BrokerLoginRequest request, HttpServletRequest httpRequest) {
    return ResponseEntity.ok(ApiResponse.success(brokerAuthService.login(request, ClientIps.of(httpRequest))));
  }

  /** Public: the invited broker chooses a password and is signed in. */
  @PostMapping("/accept-invite")
  public ResponseEntity<ApiResponse<BrokerLoginResponse>> acceptInvite(
      @RequestBody AcceptInviteRequest request, HttpServletRequest httpRequest) {
    return ResponseEntity.ok(ApiResponse.success(brokerInviteService.acceptInvite(request, ClientIps.of(httpRequest))));
  }

  /** Public: always answers success, whether or not the email belongs to a broker. */
  @PostMapping("/forgot-password")
  public ResponseEntity<ApiResponse<Void>> forgotPassword(
      @RequestBody BrokerForgotPasswordRequest request, HttpServletRequest httpRequest) {
    brokerInviteService.forgotPassword(request, ClientIps.of(httpRequest));
    return ResponseEntity.ok(ApiResponse.success(null));
  }

  /** Public: sets a new password with the one-time token from a reset email. */
  @PostMapping("/reset-password")
  public ResponseEntity<ApiResponse<Void>> resetPassword(
      @RequestBody AdminResetPasswordRequest request, HttpServletRequest httpRequest) {
    brokerInviteService.completePasswordReset(request, ClientIps.of(httpRequest));
    return ResponseEntity.ok(ApiResponse.success(null));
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
