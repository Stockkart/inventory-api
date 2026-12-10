package com.inventory.user.service.signup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.notifications.api.EmailSender;
import com.inventory.notifications.api.EmailTemplate;
import com.inventory.notifications.api.Messaging;
import com.inventory.user.domain.model.SignupOtp;
import com.inventory.user.domain.model.UserAccount;
import com.inventory.user.domain.model.UserRole;
import com.inventory.user.domain.repository.UserAccountRepository;
import com.inventory.user.rest.dto.request.SignupOtpRequest;
import com.inventory.user.rest.dto.request.SignupRequest;
import com.inventory.user.rest.dto.response.SignupOtpResponse;
import com.inventory.user.service.UserEmailLookup;
import com.inventory.user.validation.AuthValidator;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SignupOtpServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-10T06:00:00Z");
  private static final String EMAIL = "priya@example.com";
  private static final String PASSWORD = "long-enough-password";

  @Spy private FakeStore store = new FakeStore();
  @Spy private SignupOtpIpLimiter ipLimiter = new SignupOtpIpLimiter();
  @Mock private UserEmailLookup userEmailLookup;
  @Mock private Messaging messaging;
  @Mock private MetricsWrapper metrics;
  @Spy private PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(4);
  @Spy private AuthValidator authValidator = new AuthValidator();
  @InjectMocks private SignupOtpService service;

  private ListAppender<ILoggingEvent> logs;

  @BeforeEach
  void setUp() {
    service.enabled = true;
    at(NOW);
    ipLimiter.clock = Clock.fixed(NOW, ZoneOffset.UTC);
    when(messaging.canSend(EmailSender.SIGNUP_OTP)).thenReturn(true);
    logs = new ListAppender<>();
    logs.start();
    ((Logger) LoggerFactory.getLogger(SignupOtpService.class)).addAppender(logs);
  }

  @AfterEach
  void tearDown() {
    ((Logger) LoggerFactory.getLogger(SignupOtpService.class)).detachAppender(logs);
  }

  private void at(Instant instant) {
    service.clock = Clock.fixed(instant, ZoneOffset.UTC);
  }

  private static SignupOtpRequest request(String email) {
    SignupOtpRequest r = new SignupOtpRequest();
    r.setName("Priya Sharma");
    r.setEmail(email);
    r.setPassword(PASSWORD);
    r.setPhone("9876543210");
    r.setRole(UserRole.OWNER);
    return r;
  }

  /** Sends one code and returns it, as read from the queued email. */
  private String send(String email) {
    service.request(request(email), "203.0.113.1");
    return latestOtp();
  }

  private String latestOtp() {
    @SuppressWarnings({"unchecked", "rawtypes"})
    ArgumentCaptor<Map<String, Object>> vars = (ArgumentCaptor) ArgumentCaptor.forClass(Map.class);
    verify(messaging, atLeastOnce())
        .sendEmailWithTemplate(eq(EmailSender.SIGNUP_OTP), anyString(), eq(EmailTemplate.SIGNUP_OTP), vars.capture());
    return (String) vars.getValue().get("otp");
  }

  private static ErrorCode codeOf(Runnable call) {
    return assertThrows(BaseException.class, call::run).getErrorCode();
  }

  @Test
  void otpNotRequiredByDefault() {
    SignupOtpService fresh = new SignupOtpService();
    ReflectionTestUtils.setField(fresh, "messaging", messaging);
    ReflectionTestUtils.setField(fresh, "store", store);
    ReflectionTestUtils.setField(fresh, "ipLimiter", ipLimiter);
    ReflectionTestUtils.setField(fresh, "authValidator", authValidator);
    ReflectionTestUtils.setField(fresh, "passwordEncoder", passwordEncoder);
    ReflectionTestUtils.setField(fresh, "userEmailLookup", userEmailLookup);
    ReflectionTestUtils.setField(fresh, "metrics", metrics);

    SignupOtpResponse response = fresh.request(request(EMAIL), "203.0.113.1");

    assertFalse(fresh.required(new SignupRequest()));
    assertFalse(response.isOtpRequired());
    verify(messaging, never()).sendEmailWithTemplate(any(EmailSender.class), anyString(), any(), anyMap());
  }

  @Test
  void notRequiredWhenSwitchOff() {
    service.enabled = false;

    SignupOtpResponse response = service.request(request(EMAIL), "203.0.113.1");

    assertFalse(response.isOtpRequired());
    assertNull(response.getExpiresInSeconds());
    verify(store, never()).upsert(any());
    verify(store, never()).takeSend(anyString(), any());
    verify(messaging, never()).sendEmailWithTemplate(any(EmailSender.class), anyString(), any(), anyMap());
  }

  @Test
  void notRequiredWhenCannotSend() {
    when(messaging.canSend(EmailSender.SIGNUP_OTP)).thenReturn(false);

    SignupOtpResponse response = service.request(request(EMAIL), "203.0.113.1");

    assertFalse(response.isOtpRequired());
    verify(store, never()).upsert(any());
    verify(messaging, never()).sendEmailWithTemplate(any(EmailSender.class), anyString(), any(), anyMap());
  }

  @Test
  void existingEmailRefusedAnyCase() {
    // the real lookup: no exact hit, so only its case-insensitive query finds the stored Foo@x.com
    UserAccountRepository repository = mock(UserAccountRepository.class);
    MongoTemplate mongoTemplate = mock(MongoTemplate.class);
    UserAccount stored = new UserAccount();
    stored.setEmail("Foo@x.com");
    when(mongoTemplate.find(any(Query.class), eq(UserAccount.class))).thenReturn(List.of(stored));
    UserEmailLookup lookup = new UserEmailLookup();
    ReflectionTestUtils.setField(lookup, "userAccountRepository", repository);
    ReflectionTestUtils.setField(lookup, "mongoTemplate", mongoTemplate);
    ReflectionTestUtils.setField(service, "userEmailLookup", lookup);

    assertEquals(ErrorCode.USER_ALREADY_EXISTS, codeOf(() -> service.request(request("FOO@x.com"), "203.0.113.1")));
    verify(store, never()).takeSend(anyString(), any());
  }

  @Test
  void resendWithin60sRefused() {
    send(EMAIL);
    at(NOW.plusSeconds(59));

    assertEquals(ErrorCode.SIGNUP_OTP_RESEND_TOO_SOON, codeOf(() -> service.request(request(EMAIL), "203.0.113.1")));
    verify(store, times(1)).takeSend(anyString(), any());
  }

  @Test
  void sixthSendInDayRefusedEvenAfterRecordDeleted() {
    for (int i = 0; i < 5; i++) {
      at(NOW.plusSeconds(61L * i));
      service.request(request(EMAIL), "203.0.113." + i);
    }
    store.deleteByEmail(EMAIL);
    at(NOW.plusSeconds(61L * 5));

    assertEquals(ErrorCode.SIGNUP_OTP_LIMIT, codeOf(() -> service.request(request(EMAIL), "203.0.113.9")));
    assertTrue(store.byEmail.isEmpty(), "a refused send stores nothing");
  }

  @Test
  void dailyCapReachedAnswersBusyRecordsMetricWarnsOnce() {
    service.dailyCap = 2;
    service.request(request("a@x.com"), "203.0.113.1");
    service.request(request("b@x.com"), "203.0.113.2");

    assertEquals(ErrorCode.SIGNUP_BUSY, codeOf(() -> service.request(request("c@x.com"), "203.0.113.3")));
    assertEquals(ErrorCode.SIGNUP_BUSY, codeOf(() -> service.request(request("d@x.com"), "203.0.113.4")));

    verify(metrics, times(2)).record(eq("inventory_user_signup_otp_cap_hit_total"), eq(1.0), any(String[].class));
    long warns = logs.list.stream().filter(e -> e.getLevel() == Level.WARN).count();
    assertEquals(1, warns);
    assertFalse(logs.list.stream().anyMatch(e -> e.getFormattedMessage().contains("@")), "no email in logs");
  }

  @Test
  void capCountsAgainFromZeroOnTheNextIstDay() {
    service.dailyCap = 1;
    service.request(request("a@x.com"), "203.0.113.1");
    // 2026-12-10T18:30Z is midnight in India
    at(Instant.parse("2026-12-10T18:30:00Z"));

    assertTrue(service.request(request("b@x.com"), "203.0.113.2").isOtpRequired());
  }

  @Test
  void requestRefusedByDailyEmailLimitGivesItsCapSlotBack() {
    service.dailyCap = 2;
    store.sends.put("a@x.com|2026-12-10", 5);
    for (int i = 0; i < 3; i++) {
      at(NOW.plusSeconds(61L * i));
      assertEquals(ErrorCode.SIGNUP_OTP_LIMIT, codeOf(() -> service.request(request("a@x.com"), "203.0.113.1")));
    }

    assertTrue(service.request(request("b@x.com"), "203.0.113.2").isOtpRequired());
    assertTrue(service.request(request("c@x.com"), "203.0.113.3").isOtpRequired());
    assertEquals(ErrorCode.SIGNUP_BUSY, codeOf(() -> service.request(request("d@x.com"), "203.0.113.4")));
  }

  @Test
  void refundAfterMidnightResetDoesNotTouchTheNewDay() {
    service.dailyCap = 1;
    Instant nextDay = Instant.parse("2026-12-10T18:30:00Z");
    // while A's send is being refused, midnight IST passes and B takes the new day's only slot
    doAnswer(call -> {
      at(nextDay);
      service.request(request("b@x.com"), "203.0.113.2");
      return false;
    }).when(store).takeSend(eq("a@x.com"), any());

    assertEquals(ErrorCode.SIGNUP_OTP_LIMIT, codeOf(() -> service.request(request("a@x.com"), "203.0.113.1")));

    assertEquals(ErrorCode.SIGNUP_BUSY, codeOf(() -> service.request(request("c@x.com"), "203.0.113.3")));
  }

  @Test
  void ipLimitRefusesEleventhInHour() {
    for (int i = 0; i < 10; i++) {
      service.request(request("u" + i + "@x.com"), "203.0.113.1");
    }

    BaseException e = assertThrows(BaseException.class,
        () -> service.request(request("u10@x.com"), "203.0.113.1"));
    assertEquals(ErrorCode.TOO_MANY_REQUESTS, e.getErrorCode());
    assertEquals("Too many sign-up attempts, try again in an hour", e.getMessage());
    assertTrue(service.request(request("u11@x.com"), "198.51.100.7").isOtpRequired(), "other addresses still pass");
  }

  @Test
  void ipLimitCountsRefusedRequestsToo() {
    for (int i = 0; i < 10; i++) {
      SignupOtpRequest bad = request("u" + i + "@x.com");
      bad.setPassword("short");
      assertThrows(BaseException.class, () -> service.request(bad, "203.0.113.1"));
    }

    assertEquals(ErrorCode.TOO_MANY_REQUESTS, codeOf(() -> service.request(request("ok@x.com"), "203.0.113.1")));
  }

  @Test
  void sendsSixDigitOtpOnSignupOtpSender() {
    SignupOtpResponse response = service.request(request("  Priya@Example.COM "), "203.0.113.1");

    assertTrue(response.isOtpRequired());
    assertEquals(600, response.getExpiresInSeconds());
    assertEquals(60, response.getResendAfterSeconds());
    @SuppressWarnings({"unchecked", "rawtypes"})
    ArgumentCaptor<Map<String, Object>> vars = (ArgumentCaptor) ArgumentCaptor.forClass(Map.class);
    verify(messaging).sendEmailWithTemplate(
        eq(EmailSender.SIGNUP_OTP), eq(EMAIL), eq(EmailTemplate.SIGNUP_OTP), vars.capture());
    String otp = (String) vars.getValue().get("otp");
    assertTrue(otp.matches("\\d{6}"));
    SignupOtp record = store.byEmail.get(EMAIL);
    assertEquals(EMAIL, record.getEmail());
    assertTrue(passwordEncoder.matches(otp, record.getOtpHash()));
    assertTrue(passwordEncoder.matches("long-enough-password", record.getPasswordHash()));
    assertEquals("Priya Sharma", record.getName());
    assertEquals(UserRole.OWNER, record.getRole());
    assertEquals(NOW.plusSeconds(600), record.getExpiresAt());
    assertEquals(NOW, record.getLastSentAt());
    verify(store).takeSend(EMAIL, LocalDate.of(2026, 12, 10));
  }

  @Test
  void resendResetsAttempts() {
    send(EMAIL);
    for (int i = 0; i < 5; i++) {
      assertThrows(BaseException.class, () -> service.consume(EMAIL, "000000x", PASSWORD));
    }
    at(NOW.plusSeconds(61));
    String fresh = send(EMAIL);

    SignupOtp claimed = service.consume(EMAIL, fresh, PASSWORD);

    assertEquals(EMAIL, claimed.getEmail());
  }

  @Test
  void busyRequestDoesNotSpendEmailSend() {
    service.dailyCap = 0;

    assertEquals(ErrorCode.SIGNUP_BUSY, codeOf(() -> service.request(request(EMAIL), "203.0.113.1")));
    verify(store, never()).takeSend(anyString(), any());
  }

  @Test
  void wrongOtpSpendsTryThenInvalid() {
    send(EMAIL);

    assertEquals(ErrorCode.SIGNUP_OTP_INVALID, codeOf(() -> service.consume(EMAIL, "not-it", PASSWORD)));

    InOrder order = inOrder(store, passwordEncoder);
    order.verify(store).takeTry(eq(EMAIL), any());
    order.verify(passwordEncoder).matches(eq("not-it"), anyString());
    verify(passwordEncoder, times(1)).matches(anyString(), anyString());
    assertEquals(1, store.byEmail.get(EMAIL).getAttempts());
    verify(store, never()).claim(anyString(), anyString());
  }

  @Test
  void noTryLeftIsExpiredAndRecordDeleted() {
    String otp = send(EMAIL);
    store.byEmail.get(EMAIL).setAttempts(5);

    assertEquals(ErrorCode.SIGNUP_OTP_EXPIRED, codeOf(() -> service.consume(EMAIL, otp, PASSWORD)));
    verify(store).deleteByEmail(EMAIL);
    assertTrue(store.byEmail.isEmpty());
  }

  @Test
  void expiredCodeIsExpired() {
    String otp = send(EMAIL);
    at(NOW.plusSeconds(600));

    assertEquals(ErrorCode.SIGNUP_OTP_EXPIRED, codeOf(() -> service.consume(EMAIL, otp, PASSWORD)));
  }

  @Test
  void correctOtpClaimsRecord() {
    String otp = send(EMAIL);

    SignupOtp claimed = service.consume(EMAIL, otp, PASSWORD);

    assertEquals(EMAIL, claimed.getEmail());
    verify(store).claim(claimed.getId(), claimed.getOtpHash());
    assertTrue(store.byEmail.isEmpty());
  }

  @Test
  void claimLostToParallelCallIsExpired() {
    String otp = send(EMAIL);
    when(store.claim(anyString(), anyString())).thenReturn(Optional.empty());

    assertEquals(ErrorCode.SIGNUP_OTP_EXPIRED, codeOf(() -> service.consume(EMAIL, otp, PASSWORD)));
  }

  @Test
  void otpForOtherEmailIsRejected() {
    send(EMAIL);
    at(NOW.plusSeconds(1));
    String otherCode = send("other@example.com");

    assertEquals(ErrorCode.SIGNUP_OTP_INVALID, codeOf(() -> service.consume(EMAIL, otherCode, PASSWORD)));
    assertTrue(store.byEmail.containsKey("other@example.com"));
  }

  @Test
  void laterRequestWithOtherPasswordCannotBeUsedWithFirstPassword() {
    send(EMAIL);
    at(NOW.plusSeconds(61));
    SignupOtpRequest attacker = request(EMAIL);
    attacker.setPassword("attacker-password");
    service.request(attacker, "198.51.100.66");
    String latest = latestOtp();

    assertEquals(ErrorCode.SIGNUP_OTP_INVALID, codeOf(() -> service.consume(EMAIL, latest, PASSWORD)));
    assertTrue(store.byEmail.containsKey(EMAIL), "the record is kept");
    verify(store, never()).claim(anyString(), anyString());
  }

  @Test
  void blankPasswordIsInvalidAndRecordKept() {
    String otp = send(EMAIL);

    assertEquals(ErrorCode.SIGNUP_OTP_INVALID, codeOf(() -> service.consume(EMAIL, otp, " ")));
    assertEquals(ErrorCode.SIGNUP_OTP_INVALID, codeOf(() -> service.consume(EMAIL, otp, null)));
    assertTrue(store.byEmail.containsKey(EMAIL));
    verify(store, never()).claim(anyString(), anyString());
  }

  @Test
  void missingOtpIsInvalidWithoutSpendingTry() {
    send(EMAIL);

    assertEquals(ErrorCode.SIGNUP_OTP_INVALID, codeOf(() -> service.consume(EMAIL, null, PASSWORD)));
    verify(store, never()).takeTry(anyString(), any());
  }

  /** The store's documented behaviour, in memory. */
  static class FakeStore extends SignupOtpStore {
    final Map<String, SignupOtp> byEmail = new HashMap<>();
    final Map<String, Integer> sends = new HashMap<>();

    @Override
    public boolean takeSend(String email, LocalDate istDay) {
      return sends.merge(email + "|" + istDay, 1, Integer::sum) <= 5;
    }

    @Override
    public void upsert(SignupOtp record) {
      SignupOtp current = byEmail.get(record.getEmail());
      SignupOtp stored = record.toBuilder()
          .id(current == null ? UUID.randomUUID().toString() : current.getId())
          .attempts(0)
          .build();
      byEmail.put(record.getEmail(), stored);
    }

    @Override
    public Optional<SignupOtp> findByEmail(String email) {
      return Optional.ofNullable(byEmail.get(email)).map(r -> r.toBuilder().build());
    }

    @Override
    public Optional<SignupOtp> takeTry(String email, Instant now) {
      SignupOtp r = byEmail.get(email);
      if (r == null || r.getAttempts() >= 5 || !r.getExpiresAt().isAfter(now)) {
        return Optional.empty();
      }
      r.setAttempts(r.getAttempts() + 1);
      return Optional.of(r.toBuilder().build());
    }

    @Override
    public Optional<SignupOtp> claim(String id, String otpHash) {
      Optional<SignupOtp> hit = byEmail.values().stream()
          .filter(r -> r.getId().equals(id) && r.getOtpHash().equals(otpHash))
          .findFirst();
      hit.ifPresent(r -> byEmail.remove(r.getEmail()));
      return hit;
    }

    @Override
    public void deleteByEmail(String email) {
      byEmail.remove(email);
    }
  }
}
