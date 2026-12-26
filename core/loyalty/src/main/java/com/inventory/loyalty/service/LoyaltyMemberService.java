package com.inventory.loyalty.service;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import com.inventory.common.util.Emails;
import com.inventory.loyalty.domain.model.CounterCode;
import com.inventory.loyalty.domain.model.LoyaltyAccount;
import com.inventory.loyalty.domain.model.LoyaltyMembership;
import com.inventory.loyalty.domain.repository.LoyaltyAccountRepository;
import com.inventory.loyalty.domain.repository.LoyaltyMembershipRepository;
import com.inventory.loyalty.rest.dto.request.JoinCodeRequest;
import com.inventory.loyalty.rest.dto.request.JoinMemberRequest;
import com.inventory.loyalty.rest.dto.response.JoinCodeResponse;
import com.inventory.loyalty.rest.dto.response.MemberResponse;
import com.inventory.loyalty.utils.LoyaltyPhones;
import com.inventory.loyalty.utils.constants.LoyaltyMetricsConstants;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.notifications.api.EmailSender;
import com.inventory.notifications.api.EmailTemplate;
import com.inventory.notifications.api.Messaging;
import com.inventory.user.api.port.ShopDirectoryPort;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.util.HtmlUtils;

/**
 * Joining a shop's loyalty program at the counter: the cashier types name, phone and email, the
 * customer reads out the code from their email. Never logs a code or an email address.
 */
@Service
public class LoyaltyMemberService {

  static final String CONSENT_VERSION = "2026-12";
  static final int EXPIRES_IN_SECONDS = 600;
  static final int RESEND_AFTER_SECONDS = 60;
  private static final int EMAIL_SENDS_PER_DAY = 5;
  private static final int MAX_NAME = 100;
  private static final int MAX_EMAIL = 254;
  private static final int STAFF_SENDS_PER_DAY = 30;
  private static final int SHOP_SENDS_PER_DAY = 100;
  private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
  private static final SecureRandom RANDOM = new SecureRandom();
  private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");

  @Autowired
  private LoyaltySettingsService settings;

  @Autowired
  private LoyaltyAccountRepository accounts;

  @Autowired
  private LoyaltyMembershipRepository memberships;

  @Autowired
  private CounterCodeStore codes;

  @Autowired
  private EmailFailureGuard guard;

  @Autowired
  private Messaging messaging;

  @Autowired
  private PasswordEncoder passwordEncoder;

  @Autowired
  private ShopDirectoryPort shops;

  @Autowired
  private MetricsWrapper metrics;

  /** Join codes a day across all shops; the free email account is shared with sign-up codes. */
  @Value("${loyalty.code.daily-cap:50}")
  int dailyCap = 50;

  Clock clock = Clock.systemUTC();

  public JoinCodeResponse sendCode(String shopId, String userId, JoinCodeRequest request) {
    requireOn(shopId);
    String name = request.getName() == null ? "" : request.getName().trim();
    if (!StringUtils.hasText(name) || name.length() > MAX_NAME) {
      throw new ValidationException("Enter the customer's name (up to 100 characters)");
    }
    String phone = phone(request.getPhone());
    String email = email(request.getEmail());
    if (memberships.existsByShopIdAndPhone(shopId, phone) || memberships.existsByShopIdAndEmail(shopId, email)) {
      throw clash();
    }
    if (!messaging.canSend(EmailSender.CUSTOMER_OTP)) {
      throw error(ErrorCode.LOYALTY_EMAIL_UNAVAILABLE);
    }
    Instant now = clock.instant();
    String id = codeId(shopId, email);
    codes.find(id)
        .filter(c -> c.getLastSentAt() != null && now.isBefore(c.getLastSentAt().plusSeconds(RESEND_AFTER_SECONDS)))
        .ifPresent(c -> {
          throw error(ErrorCode.LOYALTY_CODE_RESEND_TOO_SOON);
        });
    takeSends(shopId, userId, email, LocalDate.ofInstant(now, IST));
    String otp = String.format("%06d", RANDOM.nextInt(1_000_000));
    codes.save(CounterCode.builder()
        .id(id)
        .otpHash(passwordEncoder.encode(otp))
        .name(name)
        .phone(phone)
        .lastSentAt(now)
        .expiresAt(now.plusSeconds(EXPIRES_IN_SECONDS))
        .build());
    messaging.sendEmailWithTemplate(EmailSender.CUSTOMER_OTP, email, EmailTemplate.LOYALTY_JOIN_CODE,
        Map.of("otp", otp, "shopName", HtmlUtils.htmlEscape(shopName(shopId))));
    return new JoinCodeResponse(EXPIRES_IN_SECONDS, RESEND_AFTER_SECONDS);
  }

  /** The name and phone joined with are the ones the code was asked for, not any sent now. */
  public MemberResponse join(String shopId, String userId, JoinMemberRequest request) {
    requireOn(shopId);
    String email = email(request.getEmail());
    Instant now = clock.instant();
    String id = codeId(shopId, email);
    CounterCode code = codes.takeTry(id, now).orElseThrow(() -> error(ErrorCode.LOYALTY_CODE_INVALID));
    if (!StringUtils.hasText(request.getCode())
        || !passwordEncoder.matches(request.getCode().trim(), code.getOtpHash())) {
      throw error(ErrorCode.LOYALTY_CODE_INVALID);
    }
    codes.claim(id, code.getOtpHash()).orElseThrow(() -> error(ErrorCode.LOYALTY_CODE_INVALID));

    // checked again before the account is written, so a join that lost a race leaves nothing behind
    if (memberships.existsByShopIdAndPhone(shopId, code.getPhone())
        || memberships.existsByShopIdAndEmail(shopId, email)) {
      throw clash();
    }

    LoyaltyMembership member = new LoyaltyMembership();
    member.setShopId(shopId);
    member.setAccountId(account(email, code, now).getId());
    member.setName(code.getName());
    member.setPhone(code.getPhone());
    member.setEmail(email);
    member.setJoinedBy(userId);
    member.setJoinedAt(now);
    try {
      memberships.insert(member);
    } catch (DuplicateKeyException e) {
      throw clash();
    }
    metrics.record(LoyaltyMetricsConstants.MEMBERS_JOINED, 1, "module", LoyaltyMetricsConstants.MODULE);
    return new MemberResponse(true, true, member.getName(), true);
  }

  public MemberResponse lookup(String shopId, String rawPhone, String rawEmail) {
    if (!settings.enabled(shopId)) {
      return new MemberResponse(false, false, null, null);
    }
    LoyaltyMembership member = memberships.findByShopIdAndPhone(shopId, phone(rawPhone)).orElse(null);
    if (member == null) {
      return new MemberResponse(true, false, null, null);
    }
    String email = Emails.normalise(rawEmail);
    if (email == null) {
      return new MemberResponse(true, true, member.getName(), null);
    }
    Instant now = clock.instant();
    // the try is taken before the compare, so parallel guesses cannot all slip under the limit
    if (!guard.takeTry(member.getId(), now)) {
      throw new BaseException(ErrorCode.LOYALTY_CODE_LIMIT, "Too many wrong emails. Try again in 15 minutes.");
    }
    boolean matches = email.equals(member.getEmail());
    if (matches) {
      guard.giveBack(member.getId());
    }
    return new MemberResponse(true, true, member.getName(), matches);
  }

  /** The member behind a phone already matched by {@link #lookup}. */
  String memberId(String shopId, String rawPhone) {
    return memberships.findByShopIdAndPhone(shopId, phone(rawPhone))
        .map(LoyaltyMembership::getId)
        .orElse(null);
  }

  private LoyaltyAccount account(String email, CounterCode code, Instant now) {
    return accounts.findByEmail(email).orElseGet(() -> {
      LoyaltyAccount account = new LoyaltyAccount();
      account.setEmail(email);
      account.setName(code.getName());
      account.setPhone(code.getPhone());
      account.setConsentAt(now);
      account.setConsentVersion(CONSENT_VERSION);
      account.setCreatedAt(now);
      try {
        return accounts.insert(account);
      } catch (DuplicateKeyException e) {
        return accounts.findByEmail(email).orElseThrow(() -> e);
      }
    });
  }

  /** Takes one send from each limit, or none of them. */
  private void takeSends(String shopId, String userId, String email, LocalDate day) {
    Map<String, Integer> limits = new LinkedHashMap<>();
    limits.put("email|" + email, EMAIL_SENDS_PER_DAY);
    limits.put("staff|" + userId, STAFF_SENDS_PER_DAY);
    limits.put("shop|" + shopId, SHOP_SENDS_PER_DAY);
    limits.put("all", dailyCap);
    List<String> taken = new ArrayList<>();
    for (Map.Entry<String, Integer> limit : limits.entrySet()) {
      if (!codes.takeSend(limit.getKey(), limit.getValue(), day)) {
        taken.forEach(key -> codes.refundSend(key, day));
        throw error(ErrorCode.LOYALTY_CODE_LIMIT);
      }
      taken.add(limit.getKey());
    }
  }

  private String shopName(String shopId) {
    ShopDirectoryPort.ShopSummary shop = shops.shops(List.of(shopId)).get(shopId);
    return shop == null || !StringUtils.hasText(shop.name()) ? "the shop" : shop.name();
  }

  private void requireOn(String shopId) {
    if (!settings.enabled(shopId)) {
      throw new ValidationException("Loyalty is off for this shop");
    }
  }

  private static String phone(String raw) {
    return LoyaltyPhones.normalise(raw)
        .orElseThrow(() -> new ValidationException("Enter a 10 digit mobile number"));
  }

  private static String email(String raw) {
    String email = Emails.normalise(raw);
    if (email == null || email.length() > MAX_EMAIL || !EMAIL.matcher(email).matches()) {
      throw new ValidationException("Enter a valid email address");
    }
    return email;
  }

  private static String codeId(String shopId, String email) {
    return "JOIN|" + shopId + "|" + email;
  }

  private static BaseException clash() {
    return error(ErrorCode.LOYALTY_MEMBER_CLASH);
  }

  private static BaseException error(ErrorCode code) {
    return new BaseException(code, code.getMessage());
  }
}
