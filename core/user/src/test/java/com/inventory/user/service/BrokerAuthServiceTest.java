package com.inventory.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.audit.AuditEntry;
import com.inventory.common.audit.AuditService;
import com.inventory.common.audit.AuditUserType;
import com.inventory.common.exception.AuthenticationException;
import com.inventory.common.exception.ValidationException;
import com.inventory.user.domain.model.BrokerSession;
import com.inventory.user.domain.model.BrokerStatus;
import com.inventory.user.domain.model.BrokerUser;
import com.inventory.user.domain.repository.BrokerSessionRepository;
import com.inventory.user.domain.repository.BrokerUserRepository;
import com.inventory.user.domain.repository.BrokerUserWriter;
import com.inventory.user.mapper.BrokerMapper;
import com.inventory.user.rest.dto.request.AdminChangePasswordRequest;
import com.inventory.user.rest.dto.request.BrokerLoginRequest;
import com.inventory.user.rest.dto.response.BrokerLoginResponse;
import com.inventory.user.rest.dto.response.BrokerResponse;
import com.inventory.user.validation.AdminUserValidator;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class BrokerAuthServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-09T06:00:00Z");
  private static final PasswordEncoder ENCODER = new BCryptPasswordEncoder(4);
  private static final String PASSWORD = "correct-horse-1";
  private static final String IP = "203.0.113.7";

  @Mock
  private BrokerUserRepository brokerUserRepository;
  @Mock
  private BrokerSessionRepository sessionRepository;
  @Mock
  private BrokerUserWriter brokerUserWriter;
  @Spy
  private PasswordEncoder passwordEncoder = ENCODER;
  @Mock
  private AdminSignInLimiter signInLimiter;
  @Mock
  private AuditService auditService;
  @Spy
  private AdminUserValidator adminUserValidator = new AdminUserValidator();

  @InjectMocks
  private BrokerAuthService service;

  @BeforeEach
  void fixClock() {
    service.clock = Clock.fixed(NOW, ZoneOffset.UTC);
  }

  @Test
  void everyStatusWithAPasswordGetsATokenAndOnlyTheHashIsStored() {
    for (BrokerStatus status : new BrokerStatus[] {
        BrokerStatus.APPROVED, BrokerStatus.PENDING, BrokerStatus.SUSPENDED, BrokerStatus.REJECTED}) {
      BrokerUser broker = broker(status);
      when(brokerUserRepository.findByEmail("b@x.io")).thenReturn(Optional.of(broker));
      when(sessionRepository.save(any(BrokerSession.class))).thenAnswer(i -> i.getArgument(0));

      BrokerLoginResponse response = service.login(new BrokerLoginRequest(" B@X.io ", PASSWORD), IP);

      assertThat(response.getToken()).isNotBlank();
      assertThat(response.getExpiresAt()).isEqualTo(NOW.plus(Duration.ofHours(12)));
      assertThat(response.getBroker().getStatus()).isEqualTo(status);
    }
    ArgumentCaptor<BrokerSession> saved = ArgumentCaptor.forClass(BrokerSession.class);
    verify(sessionRepository, org.mockito.Mockito.times(4)).save(saved.capture());
    assertThat(saved.getValue().getTokenHash()).hasSize(64);
    ArgumentCaptor<AuditEntry> audit = ArgumentCaptor.forClass(AuditEntry.class);
    verify(auditService, org.mockito.Mockito.times(4)).record(audit.capture());
    assertThat(audit.getValue().getActorType()).isEqualTo(AuditUserType.BROKER);
    assertThat(audit.getValue().getAction()).isEqualTo("BROKER_SIGNED_IN");
  }

  @Test
  void unknownEmailWrongPasswordInvitedAndLockedAllGetTheSameMessage() {
    when(brokerUserRepository.findByEmail("nobody@x.io")).thenReturn(Optional.empty());
    when(brokerUserRepository.findByEmail("b@x.io")).thenReturn(Optional.of(broker(BrokerStatus.APPROVED)));
    when(brokerUserRepository.findByEmail("inv@x.io")).thenReturn(Optional.of(
        BrokerUser.builder().id("b2").email("inv@x.io").status(BrokerStatus.INVITED).build()));
    BrokerUser locked = broker(BrokerStatus.APPROVED);
    locked.setEmail("lock@x.io");
    locked.setLockedUntil(NOW.plusSeconds(60));
    when(brokerUserRepository.findByEmail("lock@x.io")).thenReturn(Optional.of(locked));

    for (BrokerLoginRequest r : new BrokerLoginRequest[] {
        new BrokerLoginRequest("nobody@x.io", PASSWORD), new BrokerLoginRequest("b@x.io", "wrong-password"),
        new BrokerLoginRequest("inv@x.io", PASSWORD), new BrokerLoginRequest("lock@x.io", PASSWORD)}) {
      assertThatThrownBy(() -> service.login(r, IP))
          .isInstanceOf(AuthenticationException.class)
          .hasMessage(BrokerAuthService.BAD_CREDENTIALS);
    }
    verify(sessionRepository, never()).save(any());
    verify(brokerUserWriter).recordFailedLogin("b1", NOW, 20, Duration.ofMinutes(15));
  }

  @Test
  void theTwentiethFailureLocksAndIsAudited() {
    when(brokerUserRepository.findByEmail("b@x.io")).thenReturn(Optional.of(broker(BrokerStatus.APPROVED)));
    when(brokerUserWriter.recordFailedLogin("b1", NOW, 20, Duration.ofMinutes(15))).thenReturn(true);

    assertThatThrownBy(() -> service.login(new BrokerLoginRequest("b@x.io", "wrong-password"), IP))
        .hasMessage(BrokerAuthService.BAD_CREDENTIALS);
    ArgumentCaptor<AuditEntry> audit = ArgumentCaptor.forClass(AuditEntry.class);
    verify(auditService).record(audit.capture());
    assertThat(audit.getValue().getAction()).isEqualTo("BROKER_LOCKED");
  }

  @Test
  void anUnknownEmailStillCostsAPasswordCheck() {
    when(brokerUserRepository.findByEmail("nobody@x.io")).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.login(new BrokerLoginRequest("nobody@x.io", PASSWORD), IP))
        .isInstanceOf(AuthenticationException.class);
    verify(passwordEncoder).matches(eq(PASSWORD), anyString());
    verify(signInLimiter).recordFailure(IP, "nobody@x.io");
  }

  @Test
  void authenticateResolvesALiveSessionAndRejectsExpiredOnes() {
    when(sessionRepository.findByTokenHash(AdminCredentials.hashToken("tok")))
        .thenReturn(Optional.of(session(NOW.plusSeconds(60))));
    when(brokerUserRepository.findById("b1")).thenReturn(Optional.of(broker(BrokerStatus.PENDING)));
    assertThat(service.authenticate("tok").broker().getId()).isEqualTo("b1");

    when(sessionRepository.findByTokenHash(AdminCredentials.hashToken("old")))
        .thenReturn(Optional.of(session(NOW)));
    assertThatThrownBy(() -> service.authenticate("old")).isInstanceOf(AuthenticationException.class);
    verify(sessionRepository).deleteById("s1");
    assertThatThrownBy(() -> service.authenticate(" ")).isInstanceOf(AuthenticationException.class);
    assertThatThrownBy(() -> service.authenticate(null)).isInstanceOf(AuthenticationException.class);
  }

  @Test
  void logoutDeletesTheSession() {
    service.logout(new BrokerAuthentication(broker(BrokerStatus.APPROVED), session(NOW.plusSeconds(60))));
    verify(sessionRepository).deleteById("s1");
  }

  @Test
  void changePasswordRejectsWrongCurrentAndSignsOutOtherSessions() {
    BrokerAuthentication auth = new BrokerAuthentication(broker(BrokerStatus.APPROVED), session(NOW.plusSeconds(60)));

    assertThatThrownBy(() -> service.changePassword(auth, new AdminChangePasswordRequest("nope", "a-brand-new-password")))
        .isInstanceOf(ValidationException.class).hasMessageContaining("Current password");
    service.changePassword(auth, new AdminChangePasswordRequest(PASSWORD, "a-brand-new-password"));

    verify(brokerUserWriter).setPassword(eq("b1"), anyString(), eq(NOW));
    verify(sessionRepository).deleteByBrokerIdAndIdNot("b1", "s1");
  }

  @Test
  void theResponseShowsMaskedKycOnly() {
    BrokerUser b = broker(BrokerStatus.PENDING);
    b.setAadhaarCipher("CIPHER-AAD");
    b.setAadhaarLast4("1234");
    b.setBankAccountCipher("CIPHER-ACC");
    b.setBankAccountLast4("6621");

    BrokerResponse response = BrokerMapper.toResponse(b);

    assertThat(response.getKyc().getAadhaarMasked()).isEqualTo("XXXX-XXXX-1234");
    assertThat(response.getKyc().getBankAccountMasked()).isEqualTo("••••6621");
    assertThat(response.toString()).doesNotContain("CIPHER").doesNotContain("123412341234");
  }

  private static BrokerUser broker(BrokerStatus status) {
    return BrokerUser.builder().id("b1").email("b@x.io").name("B")
        .passwordHash(ENCODER.encode(PASSWORD)).status(status).build();
  }

  private static BrokerSession session(Instant expiresAt) {
    return BrokerSession.builder().id("s1").brokerId("b1").tokenHash("h").createdAt(NOW).expiresAt(expiresAt).build();
  }
}
