package com.inventory.user.service.signup;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.util.Emails;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.notifications.api.EmailSender;
import com.inventory.notifications.api.EmailTemplate;
import com.inventory.notifications.api.Messaging;
import com.inventory.user.domain.model.SignupOtp;
import com.inventory.user.rest.dto.request.SignupOtpRequest;
import com.inventory.user.rest.dto.request.SignupRequest;
import com.inventory.user.rest.dto.response.SignupOtpResponse;
import com.inventory.user.service.UserEmailLookup;
import com.inventory.user.utils.constants.UserMetricsConstants;
import com.inventory.user.validation.AuthValidator;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * The e-mailed code that a web e-mail/password sign-up must show before the account exists. Never
 * logs the code or the e-mail address.
 */
@Service
@Slf4j
public class SignupOtpService {

  static final int EXPIRES_IN_SECONDS = 600;
  static final int RESEND_AFTER_SECONDS = 60;
  private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
  private static final SecureRandom RANDOM = new SecureRandom();

  @Autowired
  private SignupOtpStore store;

  @Autowired
  private SignupOtpIpLimiter ipLimiter;

  @Autowired
  private UserEmailLookup userEmailLookup;

  @Autowired
  private PasswordEncoder passwordEncoder;

  @Autowired
  private AuthValidator authValidator;

  @Autowired
  private Messaging messaging;

  @Autowired
  private MetricsWrapper metrics;

  @Value("${email.signup-otp.enabled:false}")
  boolean enabled = false;

  /** OTP e-mails a day across all sign-ups; default half of one free Resend account's quota. */
  @Value("${signup.otp.daily-cap:50}")
  int dailyCap = 50;

  Clock clock = Clock.systemUTC();

  // shortcut: in-memory, right for one DO instance; move to Mongo if the api runs on more than one
  private final AtomicInteger capCount = new AtomicInteger();
  private LocalDate capDay;
  private LocalDate capWarnedDay;

  /**
   * True when this sign-up must show the e-mailed code: an e-mail/password sign-up (no idToken)
   * whose account will not get a worker role (no role becomes OWNER, whatever {@code source} says),
   * with the switch on and the SIGNUP_OTP sender able to send.
   */
  public boolean required(SignupRequest request) {
    return enabled
        && !StringUtils.hasText(request.getIdToken())
        && (request.getRole() == null || !request.getRole().isWorkerRole())
        && messaging.canSend(EmailSender.SIGNUP_OTP);
  }

  /** {@code POST /auth/signup/otp}: checks the sign-up and e-mails a code when one is needed. */
  public SignupOtpResponse request(SignupOtpRequest otpRequest, String clientIp) {
    ipLimiter.check(clientIp);
    SignupRequest signup = otpRequest == null ? null : toSignupRequest(otpRequest);
    authValidator.validateSignupRequest(signup);
    if (!required(signup)) {
      return new SignupOtpResponse(false, null, null);
    }
    String email = Emails.normalise(signup.getEmail());
    if (userEmailLookup.exists(email)) {
      throw new BaseException(ErrorCode.USER_ALREADY_EXISTS, "User with this email already exists");
    }
    Instant now = clock.instant();
    store.findByEmail(email)
        .filter(r -> r.getLastSentAt() != null && now.isBefore(r.getLastSentAt().plusSeconds(RESEND_AFTER_SECONDS)))
        .ifPresent(r -> {
          throw new BaseException(ErrorCode.SIGNUP_OTP_RESEND_TOO_SOON, ErrorCode.SIGNUP_OTP_RESEND_TOO_SOON.getMessage());
        });
    LocalDate istDay = LocalDate.ofInstant(now, IST);
    if (!takeCapSlot(istDay)) {
      metrics.record(UserMetricsConstants.SIGNUP_OTP_CAP_HIT, 1, "module", UserMetricsConstants.MODULE);
      throw new BaseException(ErrorCode.SIGNUP_BUSY, ErrorCode.SIGNUP_BUSY.getMessage());
    }
    if (!store.takeSend(email, istDay)) {
      // nothing was sent, so the slot goes back to the overall cap
      refundCapSlot(istDay);
      throw new BaseException(ErrorCode.SIGNUP_OTP_LIMIT, ErrorCode.SIGNUP_OTP_LIMIT.getMessage());
    }
    String otp = String.format("%06d", RANDOM.nextInt(1_000_000));
    store.upsert(SignupOtp.builder()
        .email(email)
        .otpHash(passwordEncoder.encode(otp))
        .passwordHash(passwordEncoder.encode(signup.getPassword()))
        .name(signup.getName())
        .phone(signup.getPhone())
        .shopId(signup.getShopId())
        .role(signup.getRole())
        .lastSentAt(now)
        .expiresAt(now.plusSeconds(EXPIRES_IN_SECONDS))
        .build());
    messaging.sendEmailWithTemplate(EmailSender.SIGNUP_OTP, email, EmailTemplate.SIGNUP_OTP, Map.of("otp", otp));
    return new SignupOtpResponse(true, EXPIRES_IN_SECONDS, RESEND_AFTER_SECONDS);
  }

  /**
   * Spends one try, then checks the code and the password typed at the first step, and claims the
   * record, so only one caller creates the account. The password check stops a later code request
   * for the same e-mail with another password from taking over the sign-up.
   *
   * @param email the normalised e-mail
   * @param password the password sent with this sign-up; must be the one the code was sent for
   * @return the claimed record, which the account is made from
   */
  public SignupOtp consume(String email, String otp, String password) {
    if (email == null || !StringUtils.hasText(otp)) {
      throw new BaseException(ErrorCode.SIGNUP_OTP_INVALID, ErrorCode.SIGNUP_OTP_INVALID.getMessage());
    }
    SignupOtp record = store.takeTry(email, clock.instant()).orElse(null);
    if (record == null) {
      store.deleteByEmail(email);
      throw expired();
    }
    if (!passwordEncoder.matches(otp, record.getOtpHash())
        || !StringUtils.hasText(password)
        || !passwordEncoder.matches(password, record.getPasswordHash())) {
      // the try is spent and the record kept, as for a wrong code
      throw new BaseException(ErrorCode.SIGNUP_OTP_INVALID, ErrorCode.SIGNUP_OTP_INVALID.getMessage());
    }
    return store.claim(record.getId(), record.getOtpHash()).orElseThrow(SignupOtpService::expired);
  }

  /** One slot of today's overall cap; the count starts again at midnight IST. */
  private synchronized boolean takeCapSlot(LocalDate istDay) {
    if (!istDay.equals(capDay)) {
      capDay = istDay;
      capCount.set(0);
    }
    if (capCount.incrementAndGet() <= dailyCap) {
      return true;
    }
    capCount.decrementAndGet();
    if (!istDay.equals(capWarnedDay)) {
      capWarnedDay = istDay;
      log.warn("Sign-up OTP daily cap of {} reached; new web sign-ups answer busy until midnight IST", dailyCap);
    }
    return false;
  }

  /** Gives back a slot taken on {@code istDay}; a slot from a day already reset is not refunded. */
  private synchronized void refundCapSlot(LocalDate istDay) {
    if (istDay.equals(capDay)) {
      capCount.decrementAndGet();
    }
  }

  private static BaseException expired() {
    return new BaseException(ErrorCode.SIGNUP_OTP_EXPIRED, ErrorCode.SIGNUP_OTP_EXPIRED.getMessage());
  }

  private static SignupRequest toSignupRequest(SignupOtpRequest r) {
    SignupRequest s = new SignupRequest();
    s.setName(r.getName());
    s.setEmail(r.getEmail());
    s.setPassword(r.getPassword());
    s.setPhone(r.getPhone());
    s.setShopId(r.getShopId());
    s.setRole(r.getRole());
    s.setDeviceId(r.getDeviceId());
    s.setSource(r.getSource());
    return s;
  }
}
