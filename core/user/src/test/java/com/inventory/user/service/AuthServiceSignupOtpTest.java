package com.inventory.user.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
import com.inventory.user.externalservice.GoogleTokenVerifier;
import com.inventory.user.mapper.UserMapper;
import com.inventory.user.rest.dto.request.SignupRequest;
import com.inventory.user.service.signup.SignupOtpIpLimiter;
import com.inventory.user.service.signup.SignupOtpService;
import com.inventory.user.service.signup.SignupOtpStore;
import com.inventory.user.validation.AuthValidator;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

/** {@code POST /auth/signup} with the sign-up OTP: who needs it, and what the account is made from. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AuthServiceSignupOtpTest {

  private static final String EMAIL = "priya@example.com";
  private static final String PASSWORD = "long-enough-password";

  @Mock private UserAccountRepository userAccountRepository;
  @Mock private GoogleTokenVerifier googleTokenVerifier;
  @Mock private Messaging messagingService;
  @Mock private MetricsWrapper metrics;
  @Spy private UserMapper userMapper = Mappers.getMapper(UserMapper.class);
  @Spy private PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(4);
  @Spy private AuthValidator authValidator = new AuthValidator();
  @InjectMocks private AuthService authService;

  private final SignupOtpStore store = mock(SignupOtpStore.class);
  private SignupOtpService signupOtpService;

  @BeforeEach
  void setUp() {
    RealEmailLookup.into(authService, userAccountRepository);
    signupOtpService = new SignupOtpService();
    ReflectionTestUtils.setField(signupOtpService, "enabled", true);
    ReflectionTestUtils.setField(signupOtpService, "store", store);
    ReflectionTestUtils.setField(signupOtpService, "ipLimiter", new SignupOtpIpLimiter());
    ReflectionTestUtils.setField(signupOtpService, "passwordEncoder", passwordEncoder);
    ReflectionTestUtils.setField(signupOtpService, "authValidator", authValidator);
    ReflectionTestUtils.setField(signupOtpService, "messaging", messagingService);
    ReflectionTestUtils.setField(signupOtpService, "metrics", metrics);
    ReflectionTestUtils.setField(signupOtpService, "userEmailLookup",
        ReflectionTestUtils.getField(authService, "userEmailLookup"));
    ReflectionTestUtils.setField(authService, "signupOtpService", signupOtpService);
    when(messagingService.canSend(EmailSender.SIGNUP_OTP)).thenReturn(true);
  }

  private static SignupRequest webSignup() {
    SignupRequest r = new SignupRequest();
    r.setName("Priya Sharma");
    r.setEmail(EMAIL);
    r.setPassword(PASSWORD);
    r.setPhone("9876543210");
    r.setRole(UserRole.OWNER);
    return r;
  }

  private SignupOtp storedRecord(String otp) {
    return SignupOtp.builder()
        .id("r1")
        .email(EMAIL)
        .otpHash(passwordEncoder.encode(otp))
        .passwordHash(passwordEncoder.encode(PASSWORD))
        .name("Stored Name")
        .phone("9123456780")
        .role(UserRole.OWNER)
        .attempts(1)
        .expiresAt(Instant.now().plusSeconds(600))
        .build();
  }

  private UserAccount savedAccount() {
    ArgumentCaptor<UserAccount> saved = ArgumentCaptor.forClass(UserAccount.class);
    verify(userAccountRepository, atLeastOnce()).save(saved.capture());
    return saved.getValue();
  }

  private void verifyWelcomeSent() {
    verify(messagingService).sendEmailWithTemplate(anyString(), eq(EmailTemplate.WELCOME_SIGNUP), anyMap());
  }

  @Test
  void webSignupWithoutOtpRefusedWhenRequired() {
    BaseException e = assertThrows(BaseException.class, () -> authService.signup(webSignup()));

    assertEquals(ErrorCode.SIGNUP_OTP_INVALID, e.getErrorCode());
    verify(userAccountRepository, never()).save(any());
    verify(store, never()).takeTry(anyString(), any());
  }

  @Test
  void sourceWorkerAppWithNoRoleStillNeedsOtp() {
    SignupRequest noRole = webSignup();
    noRole.setRole(null);
    noRole.setSource("worker-app");
    assertTrue(signupOtpService.required(noRole), "no role makes an OWNER, so the OTP is needed");
    BaseException noRoleRefused = assertThrows(BaseException.class, () -> authService.signup(noRole));
    // refused before any account or OTP use: AuthValidator requires a role on e-mail sign-up
    assertEquals(ErrorCode.VALIDATION_ERROR, noRoleRefused.getErrorCode());
    verify(store, never()).takeTry(anyString(), any());

    SignupRequest owner = webSignup();
    owner.setSource("worker-app");
    BaseException e = assertThrows(BaseException.class, () -> authService.signup(owner));

    assertEquals(ErrorCode.SIGNUP_OTP_INVALID, e.getErrorCode());
    verify(userAccountRepository, never()).save(any());
  }

  @Test
  void workerRoleSignupNeedsNoOtpAndGetsWelcome() {
    SignupRequest worker = webSignup();
    worker.setRole(UserRole.WORKER);
    worker.setSource("worker-app");

    authService.signup(worker);

    assertEquals(UserRole.WORKER, savedAccount().getRole());
    verify(store, never()).takeTry(anyString(), any());
    verifyWelcomeSent();
  }

  @Test
  void googleSignupNeedsNoOtpAndGetsWelcome() {
    SignupRequest google = new SignupRequest();
    google.setIdToken("google-id-token");
    google.setSignupType("google");
    google.setRole(UserRole.OWNER);
    Map<String, Object> payload = Map.of("email", EMAIL);
    when(googleTokenVerifier.verifyToken("google-id-token")).thenReturn(payload);
    when(googleTokenVerifier.getEmail(payload)).thenReturn(EMAIL);
    when(googleTokenVerifier.getName(payload)).thenReturn("Priya");

    authService.signup(google);

    assertEquals(EMAIL, savedAccount().getEmail());
    verify(store, never()).takeTry(anyString(), any());
    verifyWelcomeSent();
  }

  @Test
  void otpSignupWithSamePasswordCreatesAccount() {
    SignupOtp record = storedRecord("123456");
    when(store.takeTry(eq(EMAIL), any())).thenReturn(Optional.of(record));
    when(store.claim("r1", record.getOtpHash())).thenReturn(Optional.of(record));
    SignupRequest request = webSignup();
    request.setName("Someone Else");
    request.setOtp("123456");

    authService.signup(request);

    UserAccount account = savedAccount();
    assertEquals("Stored Name", account.getName());
    assertEquals(EMAIL, account.getEmail());
    assertEquals("9123456780", account.getPhone());
    assertEquals(UserRole.OWNER, account.getRole());
    assertEquals(record.getPasswordHash(), account.getPassword(), "stored hash, not encoded again");
    assertTrue(passwordEncoder.matches(PASSWORD, account.getPassword()));
    assertTrue(account.isActive());
    assertNull(account.getShopId());
    verify(messagingService, never()).sendEmailWithTemplate(anyString(), eq(EmailTemplate.WELCOME_SIGNUP), anyMap());
    verify(messagingService, never())
        .sendEmailWithTemplate(any(EmailSender.class), anyString(), eq(EmailTemplate.WELCOME_SIGNUP), anyMap());
  }

  @Test
  void otpSignupWithDifferentPasswordRefusedAndRecordKept() {
    SignupOtp record = storedRecord("123456");
    when(store.takeTry(eq(EMAIL), any())).thenReturn(Optional.of(record));
    SignupRequest request = webSignup();
    request.setPassword("another-password");
    request.setOtp("123456");

    BaseException e = assertThrows(BaseException.class, () -> authService.signup(request));

    assertEquals(ErrorCode.SIGNUP_OTP_INVALID, e.getErrorCode());
    assertEquals("Invalid OTP", e.getMessage());
    verify(store, never()).claim(anyString(), anyString());
    verify(store, never()).deleteByEmail(anyString());
    verify(userAccountRepository, never()).save(any());
    verify(messagingService, never()).sendEmailWithTemplate(anyString(), eq(EmailTemplate.WELCOME_SIGNUP), anyMap());
  }

  @Test
  void wrongOtpIsInvalidAndNoAccount() {
    SignupOtp record = storedRecord("123456");
    when(store.takeTry(eq(EMAIL), any())).thenReturn(Optional.of(record));
    SignupRequest request = webSignup();
    request.setOtp("654321");

    BaseException e = assertThrows(BaseException.class, () -> authService.signup(request));

    assertEquals(ErrorCode.SIGNUP_OTP_INVALID, e.getErrorCode());
    verify(userAccountRepository, never()).save(any());
  }

  @Test
  void signupWithoutOtpAcceptedWhenSwitchOff() {
    ReflectionTestUtils.setField(signupOtpService, "enabled", false);

    authService.signup(webSignup());

    assertEquals(EMAIL, savedAccount().getEmail());
    verify(store, never()).takeTry(anyString(), any());
    verifyWelcomeSent();
  }

  @Test
  void signupFindsRecordForUpperCaseAndSpacedEmail() {
    SignupOtp record = storedRecord("123456");
    when(store.takeTry(eq(EMAIL), any())).thenReturn(Optional.of(record));
    when(store.claim("r1", record.getOtpHash())).thenReturn(Optional.of(record));
    SignupRequest request = webSignup();
    request.setEmail("  Priya@Example.COM ");
    request.setOtp("123456");

    authService.signup(request);

    verify(store).takeTry(eq(EMAIL), any());
    assertEquals(EMAIL, savedAccount().getEmail());
  }
}
