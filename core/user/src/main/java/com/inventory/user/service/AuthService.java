package com.inventory.user.service;

import com.inventory.common.util.ClientUrls;
import com.inventory.common.util.Emails;
import com.inventory.notifications.api.Messaging;
import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ResourceNotFoundException;
import com.inventory.common.exception.ValidationException;
import com.inventory.user.domain.model.EndedSession;
import com.inventory.user.domain.model.SignupOtp;
import com.inventory.user.domain.model.UserAccount;
import com.inventory.user.domain.model.UserToken;
import com.inventory.user.domain.repository.EndedSessionRepository;
import com.inventory.user.domain.repository.UserAccountRepository;
import com.inventory.user.externalservice.GoogleTokenVerifier;
import com.inventory.user.mapper.UserMapper;
import com.inventory.user.rest.dto.request.AuthSource;
import com.inventory.user.rest.dto.request.ChangePasswordRequest;
import com.inventory.user.rest.dto.request.ForgotPasswordRequest;
import com.inventory.user.rest.dto.request.LoginRequest;
import com.inventory.user.rest.dto.request.ResetPasswordRequest;
import com.inventory.user.rest.dto.request.SignupRequest;
import com.inventory.user.api.port.WorkerAppAuthPort;
import com.inventory.user.rest.dto.response.ChangePasswordResponse;
import com.inventory.user.rest.dto.response.ForgotPasswordResponse;
import com.inventory.user.rest.dto.response.LoginResponse;
import com.inventory.user.rest.dto.response.LogoutResponse;
import com.inventory.user.rest.dto.response.ResetPasswordResponse;
import com.inventory.user.rest.dto.response.SignupResponse;
import com.inventory.user.service.signup.SignupOtpService;
import com.inventory.user.validation.AuthValidator;
import com.inventory.notifications.api.EmailSender;
import com.inventory.notifications.api.EmailTemplate;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.user.utils.constants.UserMetricsConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;

@Service
@Slf4j
public class AuthService {

  @Autowired
  private UserAccountRepository userAccountRepository;

  @Autowired
  private UserEmailLookup userEmailLookup;

  @Autowired
  private EndedSessionRepository endedSessionRepository;

  @Autowired
  private UserMapper userMapper;

  @Autowired
  private PasswordEncoder passwordEncoder;

  @Autowired
  private AuthValidator authValidator;

  @Autowired
  private GoogleTokenVerifier googleTokenVerifier;

  @Autowired
  private TokenValidationService tokenValidationService;

  @Autowired(required = false)
  private ShopServiceAdapter shopServiceAdapter;

  @Autowired
  private Messaging messagingService;

  @Autowired
  private MetricsWrapper metrics;

  @Autowired
  private SignupOtpService signupOtpService;

  @Autowired(required = false)
  private AuthCache authCache;

  /**
   * HR's sign-up limit and worker counters (worker-app R14.1, R14.2); optional so a slice without
   * HR still signs people up.
   */
  @Autowired(required = false)
  private WorkerAppAuthPort workerAppAuth;

  @Value("${client.url:http://localhost:3000}")
  private String clientUrl;

  @Value("${email.login-alert.enabled:true}")
  boolean loginAlertEnabled = true;

  @Value("${email.forgot-password.enabled:true}")
  boolean forgotPasswordEnabled = true;

  /**
   * What the Stockkart Team app shows when the e-mail is taken (worker-app R1.5). The web keeps
   * its own two texts; this one is answered when the sign-up asks for the WORKER role or comes from
   * the Stockkart Team app.
   */
  public static final String WORKER_DUPLICATE_EMAIL_MESSAGE =
      "An account with this email already exists. Sign in instead.";

  @Transactional(readOnly = true)
  public LoginResponse login(LoginRequest request) {
    // Read before validation so a refused request is still counted under its client (R1.8)
    String source = sourceOf(request == null ? null : request.getSource());
    try {
      // Validate login request
      authValidator.validateLoginRequest(request);

      UserAccount account;

      // Check if OAuth ID token is provided (authValidator validates loginType when idToken present)
      if (request.getIdToken() != null && !request.getIdToken().trim().isEmpty()) {
        String loginType = request.getLoginType() != null ? request.getLoginType().toLowerCase() : null;
        String email;
        Map<String, Object> payload;

        if ("google".equals(loginType)) {
          // Google authentication
          log.debug("Attempting Google login");

          // Verify Google ID token
          payload = googleTokenVerifier.verifyToken(request.getIdToken());
          email = googleTokenVerifier.getEmail(payload);

          log.debug("Google login for email: {}", email);
        } else {
          throw new ValidationException("Invalid loginType. Must be 'google' or 'facebook'");
        }
        // Find user by email. No account for a verified Google e-mail is its own code (worker-app
        // DD20): the web shows the enum's text as before, the Stockkart Team app turns it into a
        // sign-up with the same token instead of showing it.
        account = userEmailLookup.find(email)
            .orElseThrow(() -> new AuthenticationException(ErrorCode.OAUTH_ACCOUNT_NOT_FOUND,
                ErrorCode.OAUTH_ACCOUNT_NOT_FOUND.getMessage()));

      } else {
        // Email/password authentication
        log.debug("Attempting email/password login for email: {}", request.getEmail());

        // Find user by email and verify password
        account = userEmailLookup.find(request.getEmail())
            .filter(user -> {
              if (user.getPassword() == null) {
                log.warn("Login attempt for user with no password set: {}", request.getEmail());
                return false;
              }
              return passwordEncoder.matches(request.getPassword(), user.getPassword());
            })
            .orElseThrow(() -> new AuthenticationException(ErrorCode.INVALID_CREDENTIALS, "Invalid email or password"));
      }

      // Check if account is active
      if (!account.isActive()) {
        log.warn("Login attempt for deactivated account: {}", account.getEmail());
        throw new AuthenticationException(ErrorCode.ACCOUNT_DISABLED, "Account is deactivated");
      }

      log.info("User logged in successfully: {}", account.getUserId());

      // Send login notification email (async, non-blocking)
      if (messagingService != null && loginAlertEnabled) {
        messagingService.sendEmailWithTemplate(
            EmailSender.LOGIN_ALERT,
            account.getEmail(),
            EmailTemplate.LOGIN_NOTIFICATION,
            Map.of("userName", account.getName() != null ? account.getName() : "User",
                "userEmail", account.getEmail(),
                "source", source)
        );
      }

      // Create login response using mapper (tokens set automatically via @AfterMapping and saved to account)
      LoginResponse response = userMapper.toLoginResponse(account, request.getDeviceId());
      tagToken(account, response.getAccessToken(), source);
      List<UserToken> ended = endOtherWorkerAppSessions(account, response.getAccessToken(), source);

      // Populate shop information if shopId exists and adapter is available
      if (account.getShopId() != null && !account.getShopId().trim().isEmpty() && shopServiceAdapter != null) {
        ShopServiceAdapter.ShopSummary shop = shopServiceAdapter.getShopSummary(account.getShopId());
        if (shop != null) {
          response.setShop(userMapper.toShopInfo(shop));
        }
      }

      // Save account with new token
      userAccountRepository.save(account);
      if (!ended.isEmpty()) {
        evictCachedTokens(account.getUserId());
      }

      recordAuth("login", "success", source);
      countAppLogin(source, true);
      return response;

    } catch (ValidationException | AuthenticationException e) {
      log.warn("Login failed: {}", e.getMessage());
      recordAuth("login", "error", source);
      countAppLogin(source, false);
      throw e;
    } catch (DataAccessException e) {
      log.error("Database error during login: {}", e.getMessage(), e);
      recordAuth("login", "error", source);
      countAppLogin(source, false);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "Error during login");
    } catch (Exception e) {
      log.error("Unexpected error during login: {}", e.getMessage(), e);
      recordAuth("login", "error", source);
      countAppLogin(source, false);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "An unexpected error occurred");
    }
  }

  /** {@link #signup(SignupRequest, String)} with no client address: the shared "unknown" bucket. */
  @Transactional
  public SignupResponse signup(SignupRequest request) {
    return signup(request, null);
  }

  /**
   * Creates an account. A sign-up from the Stockkart Team app ({@code source = worker-app}) is
   * first put through HR's per-IP limit (worker-app R14.1: 20 an hour per address); a refusal
   * answers "Too many attempts, try again later", is counted as an error under its source, and
   * reads or writes
   * nothing. A WORKER account starts with no shop (R1.5) and is counted once on {@code
   * worker_signups_total} (R14.2).
   *
   * @param clientIp the address the server saw ({@code HttpServletRequest#getRemoteAddr()}); a
   *     proxy in front of the server should set {@code server.forward-headers-strategy} so this is
   *     the phone's address, not the proxy's
   */
  @Transactional
  public SignupResponse signup(SignupRequest request, String clientIp) {
    // Read before validation so a refused request is still counted under its client (R1.8)
    String source = sourceOf(request == null ? null : request.getSource());
    if (AuthSource.WORKER_APP.equals(source) && workerAppAuth != null
        && !workerAppAuth.admitSignup(clientIp)) {
      log.warn("Stockkart Team app sign-up refused by the per-IP limit");
      recordAuth("signup", "error", source);
      throw new BaseException(ErrorCode.HR_TOO_MANY_ATTEMPTS,
          ErrorCode.HR_TOO_MANY_ATTEMPTS_WORKER_MESSAGE);
    }
    try {
      // Validate signup request
      authValidator.validateSignupRequest(request);

      UserAccount account;
      String email;
      boolean otpSignup = false;

      // Check if OAuth ID token is provided (authValidator validates signupType when idToken present)
      if (request.getIdToken() != null && !request.getIdToken().trim().isEmpty()) {
        String signupType = request.getSignupType() != null ? request.getSignupType().toLowerCase() : null;
        Map<String, Object> payload;
        String name;

        if ("google".equals(signupType)) {
          // Google signup
          log.debug("Attempting Google signup");

          // Verify Google ID token
          payload = googleTokenVerifier.verifyToken(request.getIdToken());
          email = googleTokenVerifier.getEmail(payload);
          name = googleTokenVerifier.getName(payload);

          log.debug("Google signup for email: {}", email);
        } else {
          throw new ValidationException("Invalid signupType. Must be 'google' or 'facebook'");
        }

        // Check if user already exists
        if (userEmailLookup.exists(email)) {
          String providerName = signupType.substring(0, 1).toUpperCase() + signupType.substring(1);
          log.warn("{} signup attempt with existing email: {}", providerName, email);
          throw new ValidationException(isWorkerSignup(request, source)
              ? WORKER_DUPLICATE_EMAIL_MESSAGE
              : "User with this email already exists. Please login instead.");
        }

        // Create user account from OAuth data via mapper
        account = userMapper.toUserAccountFromOAuth(email, name, request);

      } else {
        // Email/password signup
        log.debug("Attempting email/password signup for email: {}", request.getEmail());
        email = request.getEmail();

        // Check if user already exists
        if (userEmailLookup.exists(email)) {
          log.warn("Signup attempt with existing email: {}", email);
          throw new ValidationException(isWorkerSignup(request, source)
              ? WORKER_DUPLICATE_EMAIL_MESSAGE
              : "User with this email already exists");
        }

        if (signupOtpService.required(request)) {
          // The account is made from what was stored with the code, not from fields sent again
          otpSignup = true;
          email = Emails.normalise(email);
          SignupOtp record = signupOtpService.consume(email, request.getOtp(), request.getPassword());
          SignupRequest stored = new SignupRequest();
          stored.setRole(record.getRole());
          stored.setShopId(record.getShopId());
          stored.setPhone(record.getPhone());
          // the OAuth mapping sets the same fields without hashing a password; the hash is stored
          account = userMapper.toUserAccountFromOAuth(email, record.getName(), stored);
          account.setPassword(record.getPasswordHash());
        } else {
          // Map SignupRequest to UserAccount using mapper (with password encoder context)
          account = userMapper.toUserAccount(request, passwordEncoder);
        }
      }

      // A WORKER account starts with no shop, no membership and no employee (R1.5): the shop
      // comes only from an approved join request (WorkerAccountService.claimShop).
      if (account.getRole() != null && account.getRole().isWorkerRole()) {
        account.setShopId(null);
      }

      userAccountRepository.save(account);

      log.info("User signed up successfully: {} (source={})", account.getUserId(), source);

      // Send welcome email (async, non-blocking); the OTP e-mail already welcomed an OTP sign-up
      if (messagingService != null && !otpSignup) {
        messagingService.sendEmailWithTemplate(
            account.getEmail(),
            EmailTemplate.WELCOME_SIGNUP,
            Map.of("userName", account.getName() != null ? account.getName() : "User",
                "userEmail", account.getEmail(),
                "source", source)
        );
      }

      // Create signup response using mapper (tokens set automatically via @AfterMapping and saved to account)
      SignupResponse response = userMapper.toSignupResponse(account, request.getDeviceId());
      tagToken(account, response.getAccessToken(), source);
      List<UserToken> ended = endOtherWorkerAppSessions(account, response.getAccessToken(), source);

      // Save account with new token
      userAccountRepository.save(account);
      if (!ended.isEmpty()) {
        evictCachedTokens(account.getUserId());
      }

      recordAuth("signup", "success", source);
      if (account.getRole() != null && account.getRole().isWorkerRole()) {
        countWorkerSignup();
      }
      return response;

    } catch (BaseException e) {
      log.warn("Signup failed: {}", e.getMessage());
      recordAuth("signup", "error", source);
      throw e;
    } catch (DataAccessException e) {
      log.error("Database error during signup: {}", e.getMessage(), e);
      recordAuth("signup", "error", source);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "Error during signup");
    } catch (Exception e) {
      log.error("Unexpected error during signup: {}", e.getMessage(), e);
      recordAuth("signup", "error", source);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "An unexpected error occurred");
    }
  }

  @Transactional
  public LogoutResponse logout(String userId, String accessToken) {
    try {
      authValidator.validateLogoutParams(userId, accessToken);

      log.debug("Processing logout for user: {}", userId);

      // Find user account
      UserAccount account = userAccountRepository.findById(userId)
          .orElseThrow(() -> new ResourceNotFoundException("User", "userId", userId));

      // Remove the token using UserAccount method (using accessToken to find and remove)
      String source = sourceOfToken(account, accessToken);
      String removedDeviceId = account.removeToken(null, accessToken);

      if (removedDeviceId == null) {
        log.warn("No matching token found for logout - userId: {}", userId);
        throw new ValidationException("No matching token found to logout");
      }

      // Save account with updated tokens
      userAccountRepository.save(account);

      log.info("User logged out successfully: {}, deviceId: {}, source: {}", account.getUserId(),
          removedDeviceId, source);

      recordAuth("logout", "success", source);
      return userMapper.toLogoutResponse(removedDeviceId);

    } catch (ValidationException | ResourceNotFoundException e) {
      log.warn("Logout failed: {}", e.getMessage());
      recordAuth("logout", "error");
      throw e;
    } catch (DataAccessException e) {
      log.error("Database error during logout for userId {}: {}", userId, e.getMessage(), e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "Error during logout");
    } catch (Exception e) {
      log.error("Unexpected error during logout: {}", e.getMessage(), e);
      throw new BaseException(ErrorCode.INTERNAL_SERVER_ERROR, "An unexpected error occurred");
    }
  }

  /**
   * Change the signed-in account's password. The caller must be authenticated (Bearer token) and
   * must send the current password; the account is the token's account, never one named in the body.
   * Every other session of the account is logged out; the caller's own token stays valid.
   *
   * @param currentAccessToken the caller's Bearer token (request attribute {@code accessToken})
   */
  @Transactional
  public ChangePasswordResponse changePassword(
      String userId, String currentAccessToken, ChangePasswordRequest request) {
    authValidator.validateChangePasswordRequest(request);

    UserAccount account = userAccountRepository.findById(userId)
        .orElseThrow(() -> new ResourceNotFoundException("User", "userId", userId));

    // The body email is optional; if sent it must name the signed-in account
    if (request.getEmail() != null && !request.getEmail().trim().isEmpty()
        && !request.getEmail().trim().equalsIgnoreCase(account.getEmail())) {
      throw new ValidationException("Email does not match the signed-in account");
    }
    if (account.getPassword() == null || account.getPassword().isBlank()) {
      throw new ValidationException("This account has no password. Use forgot password to set one.");
    }
    if (!passwordEncoder.matches(request.getCurrentPassword(), account.getPassword())) {
      log.warn("Change password with a wrong current password for user: {}", account.getUserId());
      throw new ValidationException("Current password is incorrect");
    }

    account.setPassword(passwordEncoder.encode(request.getPassword().trim()));
    // Someone who knew the old password may hold a session; keep only the caller's
    int revoked = revokeTokens(account, currentAccessToken);
    account.setUpdatedAt(Instant.now());
    userAccountRepository.save(account);
    evictCachedTokens(account.getUserId());

    log.info("Password changed successfully for user: {}, other sessions revoked: {}",
        account.getUserId(), revoked);
    recordAuth("reset", "success");
    return new ChangePasswordResponse("Password has been changed successfully.");
  }

  /**
   * Forgot password: generates a reset token, saves it on the user, and sends an email with the link.
   * Always returns success to prevent email enumeration (same message for existing and non-existing users).
   */
  @Transactional
  public ForgotPasswordResponse forgotPassword(ForgotPasswordRequest request) {
    if (!forgotPasswordEnabled) {
      throw new ValidationException("Password reset by email is off, contact support");
    }
    authValidator.validateForgotPasswordRequest(request);

    String email = Emails.normalise(request.getEmail());
    if (email == null) {
      // only Unicode spaces: the validator's trim() lets it through, and a null lookup would match
      // accounts that have no email
      return new ForgotPasswordResponse(
          "If an account exists with this email, you will receive a password reset link shortly.");
    }
    Optional<UserAccount> accountOpt = userEmailLookup.find(email);

    if (accountOpt.isEmpty()) {
      log.debug("Forgot password requested for non-existent email: {}", email);
      return new ForgotPasswordResponse(
          "If an account exists with this email, you will receive a password reset link shortly.");
    }

    UserAccount account = accountOpt.get();

    // OAuth-only users (no password set) cannot reset password
    if (account.getPassword() == null || account.getPassword().isBlank()) {
      log.debug("Forgot password for OAuth-only user: {}", email);
      return new ForgotPasswordResponse(
          "If an account exists with this email, you will receive a password reset link shortly.");
    }

    String token = UUID.randomUUID().toString();
    Instant expiresAt = Instant.now().plusSeconds(3600); // 1 hour

    account.setPasswordResetToken(token);
    account.setPasswordResetTokenExpiresAt(expiresAt);
    account.setUpdatedAt(Instant.now());
    userAccountRepository.save(account);

    // client.url may list several origins (website, desktop app); the e-mail link needs the website.
    String resetLink = ClientUrls.primary(clientUrl) + "/reset-password?token=" + token;

    if (messagingService != null) {
      messagingService.sendEmailWithTemplate(
          account.getEmail(),
          EmailTemplate.FORGOT_PASSWORD,
          Map.of(
              "userName", account.getName() != null ? account.getName() : "User",
              "userEmail", account.getEmail(),
              "resetLink", resetLink));
    } else {
      log.warn("MessagingService not available; reset link not sent. Link: {}", resetLink);
    }

    log.info("Password reset token generated for user: {}", account.getUserId());
    recordAuth("forgot", "success");
    return new ForgotPasswordResponse(
        "If an account exists with this email, you will receive a password reset link shortly.");
  }

  /**
   * Reset password: validates the token and updates the password.
   */
  @Transactional
  public ResetPasswordResponse resetPassword(ResetPasswordRequest request) {
    authValidator.validateResetPasswordRequest(request);

    String token = request.getToken().trim();
    UserAccount account = userAccountRepository.findByPasswordResetToken(token)
        .orElseThrow(() -> new ValidationException("Invalid or expired reset token. Please request a new password reset."));

    if (account.getPasswordResetTokenExpiresAt() == null
        || account.getPasswordResetTokenExpiresAt().isBefore(Instant.now())) {
      account.setPasswordResetToken(null);
      account.setPasswordResetTokenExpiresAt(null);
      account.setUpdatedAt(Instant.now());
      userAccountRepository.save(account);
      throw new ValidationException("Reset token has expired. Please request a new password reset.");
    }

    account.setPassword(passwordEncoder.encode(request.getNewPassword().trim()));
    account.setPasswordResetToken(null);
    account.setPasswordResetTokenExpiresAt(null);
    // The caller is not signed in: a reset logs out every session
    int revoked = revokeTokens(account, null);
    account.setUpdatedAt(Instant.now());
    userAccountRepository.save(account);
    evictCachedTokens(account.getUserId());

    log.info("Password reset successfully for user: {}, sessions revoked: {}", account.getUserId(), revoked);
    recordAuth("reset", "success");
    return new ResetPasswordResponse("Your password has been reset successfully. You can now log in.");
  }

  /**
   * Drops every token of the account except {@code keepAccessToken} (all of them when null).
   *
   * @return how many tokens were dropped
   */
  private static int revokeTokens(UserAccount account, String keepAccessToken) {
    int before = account.getTokens().size();
    account.getTokens().removeIf(t -> t == null
        || keepAccessToken == null
        || !keepAccessToken.equals(t.getAccessToken()));
    return before - account.getTokens().size();
  }

  /**
   * One Stockkart Team app session per account (team-app-fixes R7.1): a sign-in or sign-up from the
   * app ({@code source = worker-app}) removes the account's other tokens whose source is {@code
   * worker-app}; web and desktop tokens (source {@code web} or none) stay. Each removed token is
   * remembered as an {@link EndedSession} first, so its next request is answered 401 {@code
   * SIGNED_IN_ELSEWHERE} rather than a plain "invalid token" (R7.2); writing that row first means a
   * failed account save leaves the old phone signed in, never signed out without a reason. The
   * caller saves the account and evicts the cache.
   *
   * @return the removed tokens; empty for any other source
   */
  List<UserToken> endOtherWorkerAppSessions(UserAccount account, String keepAccessToken,
      String source) {
    if (!AuthSource.WORKER_APP.equals(source) || keepAccessToken == null) {
      return List.of();
    }
    List<UserToken> others = new ArrayList<>();
    for (UserToken t : account.getTokens()) {
      if (t != null && !keepAccessToken.equals(t.getAccessToken())
          && AuthSource.WORKER_APP.equals(sourceOf(t.getSource()))) {
        others.add(t);
      }
    }
    if (others.isEmpty()) {
      return others;
    }
    Instant now = Instant.now();
    Instant latest = now.plus(ENDED_SESSION_TTL);
    List<EndedSession> rows = new ArrayList<>();
    for (UserToken t : others) {
      Instant expires = t.getExpiresAt();
      // an already expired token gets the plain "expired" answer; no row is needed for it
      if (t.getAccessToken() == null || (expires != null && !expires.isAfter(now))) {
        continue;
      }
      rows.add(new EndedSession(AdminCredentials.hashToken(t.getAccessToken()),
          account.getUserId(), EndedSession.SIGNED_IN_ELSEWHERE, now,
          expires == null || expires.isAfter(latest) ? latest : expires));
    }
    if (!rows.isEmpty()) {
      endedSessionRepository.saveAll(rows);
    }
    account.getTokens().removeAll(others);
    log.info("Stockkart Team app sign-in for user {} ended {} other app session(s)",
        account.getUserId(), others.size());
    return others;
  }

  /** The longest an {@link EndedSession} is kept: a token's own lifetime (7 days). */
  static final Duration ENDED_SESSION_TTL = Duration.ofDays(7);

  /**
   * Make revoked tokens fail on the next request. The save already evicts through
   * {@link AuthCacheEvictionListener}; this does not depend on that listener being registered.
   */
  private void evictCachedTokens(String userId) {
    if (authCache != null) {
      authCache.evictUser(userId);
    }
  }

  private void recordAuth(String operation, String outcome) {
    recordAuth(operation, outcome, AuthSource.WEB);
  }

  /**
   * {@code inventory_user_auth_total{module, operation, outcome, source}}. {@code source} is one of
   * {@link AuthSource#WEB} and {@link AuthSource#WORKER_APP} (R1.8); the closed set keeps the tag
   * bounded.
   */
  private void recordAuth(String operation, String outcome, String source) {
    metrics.record(
        UserMetricsConstants.AUTH_TOTAL,
        1,
        "module",
        UserMetricsConstants.MODULE,
        "operation",
        operation,
        "outcome",
        outcome,
        "source",
        source);
  }

  /**
   * A worker-app sign-up (R1.5): the request asks for the WORKER role or names the Stockkart Team
   * app as its source. Either alone is enough, so a worker build that forgot the source still gets
   * the worker wording.
   */
  private static boolean isWorkerSignup(SignupRequest request, String source) {
    return AuthSource.WORKER_APP.equals(source)
        || (request.getRole() != null && request.getRole().isWorkerRole());
  }

  /** The metric tag for a request's {@code source}; an unknown value is counted as the web. */
  private static String sourceOf(String raw) {
    return AuthSource.tryNormalise(raw).orElse(AuthSource.WEB);
  }

  /**
   * Remembers on the token just minted which client opened the session, so the sign-out is later
   * counted under the same {@code source} (R1.8). The mapper adds the token to {@code account}
   * before this runs; the account is saved by the caller.
   */
  private static void tagToken(UserAccount account, String accessToken, String source) {
    if (account.getTokens() == null || accessToken == null) {
      return;
    }
    account.getTokens().stream()
        .filter(t -> accessToken.equals(t.getAccessToken()))
        .findFirst()
        .ifPresent(t -> t.setSource(source));
  }

  /** The {@code source} the session named when it was opened; a token without one is the web. */
  private static String sourceOfToken(UserAccount account, String accessToken) {
    if (account.getTokens() == null || accessToken == null) {
      return AuthSource.WEB;
    }
    return account.getTokens().stream()
        .filter(t -> accessToken.equals(t.getAccessToken()))
        .findFirst()
        .map(t -> sourceOf(t.getSource()))
        .orElse(AuthSource.WEB);
  }

  /**
   * {@code worker_app_logins_total{result}} for a sign-in from the Stockkart Team app (R14.2). The
   * counter is HR's and is reached through the port; a failure to count never fails the sign-in.
   */
  private void countAppLogin(String source, boolean success) {
    if (workerAppAuth == null || !AuthSource.WORKER_APP.equals(source)) {
      return;
    }
    try {
      workerAppAuth.appLogin(success);
    } catch (RuntimeException e) {
      log.warn("Could not count the Stockkart Team app login: {}", e.toString());
    }
  }

  /** {@code worker_signups_total} once per WORKER account created (R14.2); never fails the call. */
  private void countWorkerSignup() {
    if (workerAppAuth == null) {
      return;
    }
    try {
      workerAppAuth.workerSignedUp();
    } catch (RuntimeException e) {
      log.warn("Could not count the worker sign-up: {}", e.toString());
    }
  }
}

