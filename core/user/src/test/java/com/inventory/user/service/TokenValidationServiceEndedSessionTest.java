package com.inventory.user.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.constants.ErrorCode;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.exception.SessionEndedException;
import com.inventory.user.domain.model.EndedSession;
import com.inventory.user.domain.model.UserAccount;
import com.inventory.user.domain.model.UserToken;
import com.inventory.user.domain.repository.EndedSessionRepository;
import com.inventory.user.domain.repository.UserAccountRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Team-app-fixes R7.2: an ended Team-app token is refused with its reason. */
@ExtendWith(MockitoExtension.class)
class TokenValidationServiceEndedSessionTest {

  @Mock private UserAccountRepository userAccountRepository;
  @Mock private EndedSessionRepository endedSessionRepository;
  @InjectMocks private TokenValidationService service;

  private static EndedSession ended(String token, Instant expiresAt) {
    return new EndedSession(AdminCredentials.hashToken(token), "worker-1",
        EndedSession.SIGNED_IN_ELSEWHERE, Instant.now(), expiresAt);
  }

  @Test
  void anEndedTokenIsRefusedAsSignedInElsewhere() {
    when(userAccountRepository.findByAccessToken("old-phone")).thenReturn(Optional.empty());
    when(endedSessionRepository.findById(AdminCredentials.hashToken("old-phone")))
        .thenReturn(Optional.of(ended("old-phone", Instant.now().plus(Duration.ofDays(2)))));

    AuthenticationException e = assertThrows(AuthenticationException.class,
        () -> service.validateToken("old-phone"));

    SessionEndedException ended = assertInstanceOf(SessionEndedException.class, e);
    assertEquals(ErrorCode.SIGNED_IN_ELSEWHERE, ended.getErrorCode());
    assertEquals("SIGNED_IN_ELSEWHERE", ended.getReason());
    assertEquals("You signed in on another phone.", ended.getMessage());
  }

  @Test
  void anUnknownTokenStaysAPlainInvalidToken() {
    when(userAccountRepository.findByAccessToken("stolen")).thenReturn(Optional.empty());
    when(endedSessionRepository.findById(AdminCredentials.hashToken("stolen")))
        .thenReturn(Optional.empty());

    AuthenticationException e = assertThrows(AuthenticationException.class,
        () -> service.validateToken("stolen"));

    assertFalse(e instanceof SessionEndedException);
    assertEquals(ErrorCode.INVALID_CREDENTIALS, e.getErrorCode());
  }

  @Test
  void aRecordPastTheTokensExpiryNoLongerExplains() {
    when(userAccountRepository.findByAccessToken("old-phone")).thenReturn(Optional.empty());
    when(endedSessionRepository.findById(AdminCredentials.hashToken("old-phone")))
        .thenReturn(Optional.of(ended("old-phone", Instant.now().minus(Duration.ofMinutes(1)))));

    AuthenticationException e = assertThrows(AuthenticationException.class,
        () -> service.validateToken("old-phone"));

    assertFalse(e instanceof SessionEndedException);
  }

  @Test
  void aLiveTokenNeverReadsTheEndedSessions() {
    UserAccount account = new UserAccount();
    account.setUserId("worker-1");
    account.setActive(true);
    account.getTokens().add(new UserToken("live", "r", "d", Instant.now(),
        Instant.now().plus(Duration.ofDays(1))));
    when(userAccountRepository.findByAccessToken("live")).thenReturn(Optional.of(account));

    assertEquals("worker-1", service.validateToken("live").getUserId());
    verify(endedSessionRepository, never()).findById(org.mockito.ArgumentMatchers.anyString());
  }
}
