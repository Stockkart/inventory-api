package com.inventory.loyalty.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import com.inventory.loyalty.domain.model.CounterCode;
import com.inventory.loyalty.domain.model.LoyaltyAccount;
import com.inventory.loyalty.domain.model.LoyaltyMembership;
import com.inventory.loyalty.domain.repository.LoyaltyAccountRepository;
import com.inventory.loyalty.domain.repository.LoyaltyMembershipRepository;
import com.inventory.loyalty.rest.dto.request.JoinCodeRequest;
import com.inventory.loyalty.rest.dto.request.JoinMemberRequest;
import com.inventory.loyalty.rest.dto.response.MemberResponse;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.notifications.api.EmailSender;
import com.inventory.notifications.api.EmailTemplate;
import com.inventory.notifications.api.Messaging;
import com.inventory.user.api.port.ShopDirectoryPort;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class LoyaltyMemberServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-26T06:00:00Z");
  private static final LocalDate TODAY = LocalDate.of(2026, 12, 26);
  private static final String CODE_ID = "JOIN|shop-1|priya@x.in";

  @Mock private LoyaltySettingsService settings;
  @Mock private LoyaltyAccountRepository accounts;
  @Mock private LoyaltyMembershipRepository memberships;
  @Mock private CounterCodeStore codes;
  @Mock private EmailFailureGuard guard;
  @Mock private Messaging messaging;
  @Mock private PasswordEncoder passwordEncoder;
  @Mock private ShopDirectoryPort shops;
  @Mock private MetricsWrapper metrics;
  @InjectMocks private LoyaltyMemberService service;

  @BeforeEach
  void setUp() {
    service.clock = Clock.fixed(NOW, ZoneOffset.UTC);
    service.dailyCap = 50;
    lenient().when(settings.enabled("shop-1")).thenReturn(true);
    lenient().when(messaging.canSend(EmailSender.CUSTOMER_OTP)).thenReturn(true);
    lenient().when(codes.takeSend(anyString(), anyInt(), eq(TODAY))).thenReturn(true);
    lenient().when(passwordEncoder.encode(anyString())).thenReturn("hash");
    lenient().when(shops.shops(any())).thenReturn(
        Map.of("shop-1", new ShopDirectoryPort.ShopSummary("shop-1", "A <b> Shop", "APPROVED", true)));
  }

  private static JoinCodeRequest codeRequest(String phone, String email) {
    JoinCodeRequest r = new JoinCodeRequest();
    r.setName("Priya");
    r.setPhone(phone);
    r.setEmail(email);
    return r;
  }

  private static JoinMemberRequest joinRequest(String code) {
    JoinMemberRequest r = new JoinMemberRequest();
    r.setEmail(" Priya@X.in ");
    r.setCode(code);
    return r;
  }

  private static ErrorCode codeOf(org.junit.jupiter.api.function.Executable call) {
    return assertThrows(BaseException.class, call).getErrorCode();
  }

  @Test
  void aCodeIsSavedForTheNormalisedPhoneAndEmailAndMailedWithTheShopNameEscaped() {
    service.sendCode("shop-1", "staff-1", codeRequest("+91 98765-43210", " Priya@X.in "));

    ArgumentCaptor<CounterCode> saved = ArgumentCaptor.forClass(CounterCode.class);
    verify(codes).save(saved.capture());
    assertEquals(CODE_ID, saved.getValue().getId());
    assertEquals("9876543210", saved.getValue().getPhone());
    assertEquals(NOW.plusSeconds(600), saved.getValue().getExpiresAt());
    @SuppressWarnings("unchecked")
    ArgumentCaptor<Map<String, Object>> variables = ArgumentCaptor.forClass(Map.class);
    verify(messaging).sendEmailWithTemplate(eq(EmailSender.CUSTOMER_OTP), eq("priya@x.in"),
        eq(EmailTemplate.LOYALTY_JOIN_CODE), variables.capture());
    assertEquals("A &lt;b&gt; Shop", variables.getValue().get("shopName"));
    assertTrue(variables.getValue().get("otp").toString().matches("\\d{6}"));
  }

  @Test
  void aPhoneWrittenWithALeadingZeroIsTheSamePhone() {
    service.sendCode("shop-1", "staff-1", codeRequest("098765 43210", "priya@x.in"));

    verify(memberships).existsByShopIdAndPhone("shop-1", "9876543210");
  }

  @Test
  void noCodeWhileLoyaltyIsOffOrTheDetailsAreBad() {
    assertThrows(ValidationException.class,
        () -> service.sendCode("shop-1", "staff-1", codeRequest("12345", "priya@x.in")));
    assertThrows(ValidationException.class,
        () -> service.sendCode("shop-1", "staff-1", codeRequest("9876543210", "not-an-email")));
    when(settings.enabled("shop-1")).thenReturn(false);
    assertThrows(ValidationException.class,
        () -> service.sendCode("shop-1", "staff-1", codeRequest("9876543210", "priya@x.in")));
    verify(codes, never()).save(any());
  }

  @Test
  void aPhoneOrEmailAlreadyInThisShopIsRefusedWithoutSayingWhose() {
    when(memberships.existsByShopIdAndPhone("shop-1", "9876543210")).thenReturn(true);

    BaseException refused = assertThrows(BaseException.class,
        () -> service.sendCode("shop-1", "staff-1", codeRequest("9876543210", "priya@x.in")));

    assertEquals("These details can't be used to join here. Ask the shop owner.", refused.getMessage());
  }

  @Test
  void aUsedUpShopLimitGivesBackTheEarlierOnesAndSendsNothing() {
    when(codes.takeSend("shop|shop-1", 100, TODAY)).thenReturn(false);

    assertEquals(ErrorCode.LOYALTY_CODE_LIMIT,
        codeOf(() -> service.sendCode("shop-1", "staff-1", codeRequest("9876543210", "priya@x.in"))));

    verify(codes).refundSend("email|priya@x.in", TODAY);
    verify(codes).refundSend("staff|staff-1", TODAY);
    verify(codes, never()).save(any());
  }

  @Test
  void noSecondCodeInsideSixtySeconds() {
    when(codes.find(CODE_ID)).thenReturn(Optional.of(CounterCode.builder().lastSentAt(NOW.minusSeconds(30)).build()));

    assertEquals(ErrorCode.LOYALTY_CODE_RESEND_TOO_SOON,
        codeOf(() -> service.sendCode("shop-1", "staff-1", codeRequest("9876543210", "priya@x.in"))));
  }

  @Test
  void nothingIsCountedWhenEmailCannotBeSent() {
    when(messaging.canSend(EmailSender.CUSTOMER_OTP)).thenReturn(false);

    assertEquals(ErrorCode.LOYALTY_EMAIL_UNAVAILABLE,
        codeOf(() -> service.sendCode("shop-1", "staff-1", codeRequest("9876543210", "priya@x.in"))));
    verify(codes, never()).takeSend(anyString(), anyInt(), any());
  }

  @Test
  void aWrongCodeJoinsNobody() {
    when(codes.takeTry(CODE_ID, NOW)).thenReturn(Optional.of(CounterCode.builder().id(CODE_ID).otpHash("hash").build()));
    when(passwordEncoder.matches("000000", "hash")).thenReturn(false);

    assertEquals(ErrorCode.LOYALTY_CODE_INVALID,
        codeOf(() -> service.join("shop-1", "staff-1", joinRequest("000000"))));
    verify(memberships, never()).insert(any(LoyaltyMembership.class));
  }

  @Test
  void theRightCodeMakesTheAccountAndMembershipFromTheDetailsTheCodeWasAskedFor() {
    CounterCode code = CounterCode.builder().id(CODE_ID).otpHash("hash").name("Priya").phone("9876543210").build();
    when(codes.takeTry(CODE_ID, NOW)).thenReturn(Optional.of(code));
    when(passwordEncoder.matches("123456", "hash")).thenReturn(true);
    when(codes.claim(CODE_ID, "hash")).thenReturn(Optional.of(code));
    when(accounts.findByEmail("priya@x.in")).thenReturn(Optional.empty());
    when(accounts.insert(any(LoyaltyAccount.class))).thenAnswer(i -> {
      LoyaltyAccount a = i.getArgument(0);
      a.setId("acc-1");
      return a;
    });

    MemberResponse joined = service.join("shop-1", "staff-1", joinRequest("123456"));

    assertTrue(joined.isMember());
    ArgumentCaptor<LoyaltyAccount> account = ArgumentCaptor.forClass(LoyaltyAccount.class);
    verify(accounts).insert(account.capture());
    assertEquals(NOW, account.getValue().getConsentAt());
    assertEquals(LoyaltyMemberService.CONSENT_VERSION, account.getValue().getConsentVersion());
    ArgumentCaptor<LoyaltyMembership> member = ArgumentCaptor.forClass(LoyaltyMembership.class);
    verify(memberships).insert(member.capture());
    assertEquals("acc-1", member.getValue().getAccountId());
    assertEquals("9876543210", member.getValue().getPhone());
    assertEquals("priya@x.in", member.getValue().getEmail());
    assertEquals("staff-1", member.getValue().getJoinedBy());
  }

  @Test
  void anExistingAccountIsReusedAndNotRenamedAndASecondTillGetsTheClash() {
    CounterCode code = CounterCode.builder().id(CODE_ID).otpHash("hash").name("Other").phone("9876543210").build();
    when(codes.takeTry(CODE_ID, NOW)).thenReturn(Optional.of(code));
    when(passwordEncoder.matches("123456", "hash")).thenReturn(true);
    when(codes.claim(CODE_ID, "hash")).thenReturn(Optional.of(code));
    when(accounts.findByEmail("priya@x.in")).thenReturn(Optional.of(new LoyaltyAccount()));
    when(memberships.insert(any(LoyaltyMembership.class))).thenThrow(new DuplicateKeyException("dup"));

    assertEquals(ErrorCode.LOYALTY_MEMBER_CLASH,
        codeOf(() -> service.join("shop-1", "staff-1", joinRequest("123456"))));
    verify(accounts, never()).insert(any(LoyaltyAccount.class));
    verify(accounts, never()).save(any());
  }

  private static LoyaltyMembership member() {
    LoyaltyMembership m = new LoyaltyMembership();
    m.setId("m-1");
    m.setName("Priya");
    m.setPhone("9876543210");
    m.setEmail("priya@x.in");
    return m;
  }

  @Test
  void lookupMatchesTheEmailIgnoringCaseAndGivesTheTryBack() {
    when(memberships.findByShopIdAndPhone("shop-1", "9876543210")).thenReturn(Optional.of(member()));
    when(guard.takeTry("m-1", NOW)).thenReturn(true);

    MemberResponse found = service.lookup("shop-1", "9876543210", " PRIYA@x.in");

    assertEquals(Boolean.TRUE, found.getEmailMatches());
    assertEquals("Priya", found.getName());
    verify(guard).giveBack("m-1");
  }

  @Test
  void aWrongEmailKeepsTheTrySpentAndAnUnknownPhoneIsNotAMember() {
    when(memberships.findByShopIdAndPhone("shop-1", "9876543210")).thenReturn(Optional.of(member()));
    when(memberships.findByShopIdAndPhone("shop-1", "9000000000")).thenReturn(Optional.empty());
    when(guard.takeTry("m-1", NOW)).thenReturn(true);

    assertEquals(Boolean.FALSE, service.lookup("shop-1", "9876543210", "x@x.in").getEmailMatches());
    verify(guard, never()).giveBack(anyString());

    MemberResponse unknown = service.lookup("shop-1", "9000000000", null);
    assertFalse(unknown.isMember());
    assertNull(unknown.getEmailMatches());
  }

  @Test
  void aMemberWithNoTryLeftIsNotCheckedEvenWithTheRightEmail() {
    when(memberships.findByShopIdAndPhone("shop-1", "9876543210")).thenReturn(Optional.of(member()));
    when(guard.takeTry("m-1", NOW)).thenReturn(false);

    assertEquals(ErrorCode.LOYALTY_CODE_LIMIT,
        codeOf(() -> service.lookup("shop-1", "9876543210", "priya@x.in")));
  }

  @Test
  void aJoinThatLostTheRaceMakesNoAccount() {
    CounterCode code = CounterCode.builder().id(CODE_ID).otpHash("hash").name("Priya").phone("9876543210").build();
    when(codes.takeTry(CODE_ID, NOW)).thenReturn(Optional.of(code));
    when(passwordEncoder.matches("123456", "hash")).thenReturn(true);
    when(codes.claim(CODE_ID, "hash")).thenReturn(Optional.of(code));
    when(memberships.existsByShopIdAndPhone("shop-1", "9876543210")).thenReturn(true);

    assertEquals(ErrorCode.LOYALTY_MEMBER_CLASH,
        codeOf(() -> service.join("shop-1", "staff-1", joinRequest("123456"))));
    verify(accounts, never()).insert(any(LoyaltyAccount.class));
  }

  @Test
  void overlongNamesAndEmailsAreRefused() {
    JoinCodeRequest longName = codeRequest("9876543210", "priya@x.in");
    longName.setName("a".repeat(101));
    assertThrows(ValidationException.class, () -> service.sendCode("shop-1", "staff-1", longName));
    assertThrows(ValidationException.class,
        () -> service.sendCode("shop-1", "staff-1", codeRequest("9876543210", "a".repeat(250) + "@x.in")));
  }
}
