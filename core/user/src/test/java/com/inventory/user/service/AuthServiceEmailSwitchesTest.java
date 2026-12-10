package com.inventory.user.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.ValidationException;
import com.inventory.metrics.MetricsWrapper;
import com.inventory.notifications.api.EmailSender;
import com.inventory.notifications.api.EmailTemplate;
import com.inventory.notifications.api.Messaging;
import com.inventory.user.domain.model.UserAccount;
import com.inventory.user.domain.model.UserRole;
import com.inventory.user.domain.repository.UserAccountRepository;
import com.inventory.user.mapper.UserMapper;
import com.inventory.user.rest.dto.request.ForgotPasswordRequest;
import com.inventory.user.rest.dto.request.LoginRequest;
import com.inventory.user.rest.dto.response.LoginResponse;
import com.inventory.user.validation.AuthValidator;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * The login alert and forgot-password switches, and the case-insensitive e-mail lookup both paths
 * use.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AuthServiceEmailSwitchesTest {

  private static final String EMAIL = "priya@example.com";
  private static final String PASSWORD = "long-enough-password";

  private UserAccount account;

  @Mock private UserAccountRepository userAccountRepository;
  @Mock private MetricsWrapper metrics;
  @Mock private Messaging messagingService;
  @Mock private MongoTemplate mongoTemplate;
  @Spy private UserMapper userMapper = Mappers.getMapper(UserMapper.class);
  @Spy private PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
  @Spy private AuthValidator authValidator = new AuthValidator();
  @InjectMocks private AuthService authService;

  @BeforeEach
  void setUp() {
    RealEmailLookup.into(authService, userAccountRepository, mongoTemplate);
    account = new UserAccount();
    account.setUserId("u-1");
    account.setName("Priya");
    account.setEmail(EMAIL);
    account.setPassword(passwordEncoder.encode(PASSWORD));
    account.setRole(UserRole.OWNER);
    account.setActive(true);
    account.setUpdatedAt(Instant.parse("2026-01-01T00:00:00Z"));
    when(userAccountRepository.findByEmail(EMAIL)).thenReturn(Optional.of(account));
  }

  private void login() {
    LoginRequest request = new LoginRequest();
    request.setEmail(EMAIL);
    request.setPassword(PASSWORD);
    authService.login(request);
  }

  @Test
  void loginAlertSentOnLoginAlertSender() {
    login();

    verify(messagingService)
        .sendEmailWithTemplate(
            eq(EmailSender.LOGIN_ALERT), eq(EMAIL), eq(EmailTemplate.LOGIN_NOTIFICATION), anyMap());
  }

  @Test
  void loginAlertNotQueuedWhenSwitchOff() {
    authService.loginAlertEnabled = false;

    login();

    verify(messagingService, never()).sendEmailWithTemplate(any(EmailSender.class), anyString(), any(), anyMap());
    verify(messagingService, never()).sendEmailWithTemplate(anyString(), any(), anyMap());
  }

  @Test
  void forgotPasswordOffAnswersContactSupport() {
    authService.forgotPasswordEnabled = false;
    ForgotPasswordRequest request = new ForgotPasswordRequest();
    request.setEmail(EMAIL);

    ValidationException e =
        assertThrows(ValidationException.class, () -> authService.forgotPassword(request));

    assertEquals("Password reset by email is off, contact support", e.getMessage());
    verify(userAccountRepository, never()).findByEmail(any());
    verify(userAccountRepository, never()).save(any());
  }

  @Test
  void loginWithOtherCaseFindsStoredAccount() {
    account.setEmail("Foo@x.com");
    when(mongoTemplate.find(any(Query.class), eq(UserAccount.class))).thenReturn(List.of(account));
    LoginRequest request = new LoginRequest();
    request.setEmail("FOO@x.com");
    request.setPassword(PASSWORD);

    LoginResponse response = authService.login(request);

    assertEquals("u-1", response.getUser().getUserId());
  }

  @Test
  void forgotPasswordWithOtherCaseFindsStoredAccount() {
    account.setEmail("Foo@x.com");
    when(mongoTemplate.find(any(Query.class), eq(UserAccount.class))).thenReturn(List.of(account));
    ForgotPasswordRequest request = new ForgotPasswordRequest();
    request.setEmail("fOO@X.com");

    authService.forgotPassword(request);

    verify(userAccountRepository).save(account);
    assertNotNull(account.getPasswordResetToken());
  }
}
