package com.inventory.user.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.metrics.MetricsWrapper;
import com.inventory.notifications.api.Messaging;
import com.inventory.user.domain.model.EndedSession;
import com.inventory.user.domain.model.UserAccount;
import com.inventory.user.domain.model.UserRole;
import com.inventory.user.domain.model.UserToken;
import com.inventory.user.domain.repository.EndedSessionRepository;
import com.inventory.user.domain.repository.UserAccountRepository;
import com.inventory.user.externalservice.GoogleTokenVerifier;
import com.inventory.user.mapper.UserMapper;
import com.inventory.user.rest.dto.request.LoginRequest;
import com.inventory.user.rest.dto.response.LoginResponse;
import com.inventory.user.validation.AuthValidator;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * Team-app-fixes R7.1: a Stockkart Team app sign-in ends the account's other app sessions and
 * nothing else; each ended token is remembered (hashed) so its next call can be told why.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AuthServiceWorkerAppSessionTest {

  private static final String EMAIL = "priya@example.com";
  private static final String PASSWORD = "long-enough-password";

  @Mock private UserAccountRepository userAccountRepository;
  @Mock private EndedSessionRepository endedSessionRepository;
  @Mock private GoogleTokenVerifier googleTokenVerifier;
  @Mock private TokenValidationService tokenValidationService;
  @Mock private ShopServiceAdapter shopServiceAdapter;
  @Mock private Messaging messagingService;
  @Mock private MetricsWrapper metrics;
  @Mock private AuthCache authCache;
  @Spy private UserMapper userMapper = Mappers.getMapper(UserMapper.class);
  @Spy private PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
  @Spy private AuthValidator authValidator = new AuthValidator();
  @InjectMocks private AuthService authService;

  private UserAccount account;

  @BeforeEach
  void setUp() {
    RealEmailLookup.into(authService, userAccountRepository);
    account = new UserAccount();
    account.setUserId("worker-1");
    account.setName("Priya");
    account.setEmail(EMAIL);
    account.setPassword(passwordEncoder.encode(PASSWORD));
    account.setRole(UserRole.WORKER);
    account.setActive(true);
    when(userAccountRepository.findByEmail(EMAIL)).thenReturn(Optional.of(account));
  }

  private static UserToken token(String access, String source, Instant expiresAt) {
    UserToken t = new UserToken(access, "r-" + access, "d-" + access,
        expiresAt.minus(Duration.ofDays(7)), expiresAt);
    t.setSource(source);
    return t;
  }

  private LoginRequest login(String source) {
    LoginRequest r = new LoginRequest();
    r.setEmail(EMAIL);
    r.setPassword(PASSWORD);
    r.setSource(source);
    return r;
  }

  private Set<String> tokensLeft() {
    return account.getTokens().stream().map(UserToken::getAccessToken).collect(Collectors.toSet());
  }

  @Test
  void anAppSignInEndsTheOtherAppSessionsAndKeepsWebOnes() {
    Instant later = Instant.now().plus(Duration.ofDays(3));
    account.getTokens().add(token("old-phone", "worker-app", later));
    account.getTokens().add(token("browser", "web", later));
    account.getTokens().add(token("desktop", null, later));

    LoginResponse response = authService.login(login("worker-app"));

    assertEquals(Set.of("browser", "desktop", response.getAccessToken()), tokensLeft());
    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<EndedSession>> rows = ArgumentCaptor.forClass(List.class);
    verify(endedSessionRepository).saveAll(rows.capture());
    assertEquals(1, rows.getValue().size());
    EndedSession row = rows.getValue().get(0);
    assertEquals(AdminCredentials.hashToken("old-phone"), row.getTokenHash());
    assertEquals("worker-1", row.getUserId());
    assertEquals(EndedSession.SIGNED_IN_ELSEWHERE, row.getReason());
    // kept as long as the ended token would have lived, never the raw token
    assertEquals(later, row.getExpiresAt());
    assertFalse(row.getTokenHash().contains("old-phone"));
    verify(authCache).evictUser("worker-1");
  }

  @Test
  void theEndedSessionIsRecordedBeforeTheAccountLosesTheToken() {
    account.getTokens().add(token("old-phone", "worker-app", Instant.now().plus(Duration.ofDays(1))));

    authService.login(login("worker-app"));

    InOrder order = inOrder(endedSessionRepository, userAccountRepository);
    order.verify(endedSessionRepository).saveAll(any());
    order.verify(userAccountRepository).save(account);
  }

  @Test
  void aWebSignInEndsNothing() {
    Instant later = Instant.now().plus(Duration.ofDays(3));
    account.getTokens().add(token("old-phone", "worker-app", later));

    LoginResponse response = authService.login(login("web"));

    assertEquals(Set.of("old-phone", response.getAccessToken()), tokensLeft());
    verify(endedSessionRepository, never()).saveAll(any());
    verify(authCache, never()).evictUser(any());
  }

  @Test
  void anAlreadyExpiredAppTokenIsDroppedWithoutARow() {
    account.getTokens().add(token("lapsed", "worker-app", Instant.now().minus(Duration.ofHours(1))));

    LoginResponse response = authService.login(login("worker-app"));

    assertEquals(Set.of(response.getAccessToken()), tokensLeft());
    verify(endedSessionRepository, never()).saveAll(any());
  }

  @Test
  void theFirstAppSignInEndsNothing() {
    LoginResponse response = authService.login(login("worker-app"));

    assertTrue(tokensLeft().contains(response.getAccessToken()));
    verify(endedSessionRepository, never()).saveAll(any());
  }
}
