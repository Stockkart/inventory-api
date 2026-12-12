package com.inventory.user.rest.controller;


import com.inventory.metrics.annotation.Latency;
import com.inventory.metrics.annotation.RecordRequestRate;
import com.inventory.metrics.annotation.RecordStatusCodes;
import com.inventory.common.dto.response.ApiResponse;
import com.inventory.common.util.ClientIps;
import com.inventory.user.rest.dto.request.ChangePasswordRequest;
import com.inventory.user.rest.dto.request.ForgotPasswordRequest;
import com.inventory.user.rest.dto.request.LoginRequest;
import com.inventory.user.rest.dto.request.ResetPasswordRequest;
import com.inventory.user.rest.dto.request.SignupOtpRequest;
import com.inventory.user.rest.dto.request.SignupRequest;
import com.inventory.user.rest.dto.response.ChangePasswordResponse;
import com.inventory.user.rest.dto.response.ForgotPasswordResponse;
import com.inventory.user.rest.dto.response.LoginResponse;
import com.inventory.user.rest.dto.response.LogoutResponse;
import com.inventory.user.rest.dto.response.ResetPasswordResponse;
import com.inventory.user.rest.dto.response.SeenGuidesResponse;
import com.inventory.user.rest.dto.response.SignupOtpResponse;
import com.inventory.user.rest.dto.response.SignupResponse;
import com.inventory.user.rest.dto.response.UserResponse;
import com.inventory.user.mapper.UserMapper;
import com.inventory.user.service.AuthService;
import com.inventory.user.service.GuideSeenService;
import com.inventory.user.service.UserShopMembershipService;
import com.inventory.user.service.signup.SignupOtpService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@Latency(module = "user")
@RecordRequestRate(module = "user")
@RecordStatusCodes(module = "user")
public class AuthController {

  @Autowired
  private AuthService authService;

  @Autowired
  private SignupOtpService signupOtpService;

  @Autowired
  private UserMapper userMapper;

  @Autowired(required = false)
  private UserShopMembershipService membershipService;

  @Autowired
  private GuideSeenService guideSeenService;

  @PostMapping("/login")
  public ResponseEntity<ApiResponse<LoginResponse>> login(@RequestBody LoginRequest request) {
    return ResponseEntity.ok(ApiResponse.success(authService.login(request)));
  }

  @PostMapping("/signup")
  public ResponseEntity<ApiResponse<SignupResponse>> signup(@RequestBody SignupRequest request,
      HttpServletRequest httpRequest) {
    return ResponseEntity.ok(ApiResponse.success(
        authService.signup(request, httpRequest.getRemoteAddr())));
  }

  /** Public: e-mails the sign-up code when the sign-up needs one (step 1 of a web e-mail sign-up). */
  @PostMapping("/signup/otp")
  public ResponseEntity<ApiResponse<SignupOtpResponse>> signupOtp(@RequestBody SignupOtpRequest request,
      HttpServletRequest httpRequest) {
    return ResponseEntity.ok(ApiResponse.success(
        signupOtpService.request(request, ClientIps.of(httpRequest))));
  }

  @PostMapping("/change-password")
  public ResponseEntity<ApiResponse<ChangePasswordResponse>> changePassword(
      @RequestBody ChangePasswordRequest request, HttpServletRequest httpRequest) {
    // Authenticated endpoint: the account is the token's (set by AuthenticationInterceptor)
    String userId = (String) httpRequest.getAttribute("userId");
    String accessToken = (String) httpRequest.getAttribute("accessToken");
    if (userId == null) {
      throw new com.inventory.common.exception.AuthenticationException(
          com.inventory.common.constants.ErrorCode.UNAUTHORIZED,
          "User not authenticated");
    }
    // The caller's token survives; the account's other sessions are logged out
    return ResponseEntity.ok(ApiResponse.success(authService.changePassword(userId, accessToken, request)));
  }

  @PostMapping("/forgot-password")
  public ResponseEntity<ApiResponse<ForgotPasswordResponse>> forgotPassword(
      @RequestBody ForgotPasswordRequest request) {
    return ResponseEntity.ok(ApiResponse.success(authService.forgotPassword(request)));
  }

  @PostMapping("/reset-password")
  public ResponseEntity<ApiResponse<ResetPasswordResponse>> resetPassword(
      @RequestBody ResetPasswordRequest request) {
    return ResponseEntity.ok(ApiResponse.success(authService.resetPassword(request)));
  }

  @PostMapping("/logout")
  public ResponseEntity<ApiResponse<LogoutResponse>> logout(HttpServletRequest request) {
    // Get userId and accessToken from request attributes (set by AuthenticationInterceptor)
    String userId = (String) request.getAttribute("userId");
    String accessToken = (String) request.getAttribute("accessToken");

    if (userId == null || accessToken == null) {
      throw new com.inventory.common.exception.AuthenticationException(
          com.inventory.common.constants.ErrorCode.UNAUTHORIZED,
          "User not authenticated");
    }

    return ResponseEntity.ok(ApiResponse.success(authService.logout(userId, accessToken)));
  }

  @GetMapping("/me")
  public ResponseEntity<ApiResponse<UserResponse>> getCurrentUser(HttpServletRequest request) {
    // User is already authenticated by interceptor, get from request attributes
    com.inventory.user.domain.model.UserAccount userAccount =
        (com.inventory.user.domain.model.UserAccount) request.getAttribute("userAccount");

    if (userAccount == null) {
      throw new com.inventory.common.exception.AuthenticationException(
          com.inventory.common.constants.ErrorCode.UNAUTHORIZED,
          "User not authenticated");
    }

    UserResponse response = userMapper.toUserResponse(userAccount);
    if (membershipService != null) {
      response.setShops(membershipService.getShopsForUser(userAccount.getUserId()).getData());
    }
    return ResponseEntity.ok(ApiResponse.success(response));
  }

  /**
   * {@code PUT /me/guides/{guideId}/seen}: remembers that the signed-in user has finished or
   * dismissed a page tour or checklist (guided-tour R4.2). Bearer only; acts on the token's user and
   * never takes a user id. Calling it again with the same id changes nothing. 400 for an id that is
   * not a guide id or when the account's list is full.
   */
  @PutMapping("/me/guides/{guideId}/seen")
  public ResponseEntity<ApiResponse<SeenGuidesResponse>> markGuideSeen(
      @PathVariable String guideId, HttpServletRequest request) {
    // set by AuthenticationInterceptor from the validated token
    String userId = (String) request.getAttribute("userId");
    if (userId == null || userId.isBlank()) {
      throw new com.inventory.common.exception.AuthenticationException(
          com.inventory.common.constants.ErrorCode.UNAUTHORIZED,
          "User not authenticated");
    }
    return ResponseEntity.ok(ApiResponse.success(
        new SeenGuidesResponse(guideSeenService.markSeen(userId, guideId))));
  }
}
