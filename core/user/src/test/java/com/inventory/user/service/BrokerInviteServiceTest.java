package com.inventory.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.audit.AuditEntry;
import com.inventory.common.audit.AuditService;
import com.inventory.common.audit.AuditUserType;
import com.inventory.common.exception.ValidationException;
import com.inventory.notifications.api.Messaging;
import com.inventory.user.domain.model.AdminUser;
import com.inventory.user.domain.model.BrokerSession;
import com.inventory.user.api.BrokerStatus;
import com.inventory.user.domain.model.BrokerUser;
import com.inventory.user.domain.model.UserAccount;
import com.inventory.user.domain.repository.AdminUserRepository;
import com.inventory.user.domain.repository.BrokerSessionRepository;
import com.inventory.user.domain.repository.BrokerUserRepository;
import com.inventory.user.domain.repository.BrokerUserWriter;
import com.inventory.user.domain.repository.UserAccountRepository;
import com.inventory.user.rest.dto.request.AcceptInviteRequest;
import com.inventory.user.rest.dto.request.AdminResetPasswordRequest;
import com.inventory.user.rest.dto.request.BrokerForgotPasswordRequest;
import com.inventory.user.rest.dto.request.BrokerInviteRequest;
import com.inventory.user.rest.dto.response.BrokerLoginResponse;
import com.inventory.user.rest.dto.response.BrokerResponse;
import com.inventory.user.validation.AdminUserValidator;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class BrokerInviteServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-09T06:00:00Z");
  private static final String IP = "203.0.113.7";
  private static final String NEW_PASSWORD = "a-brand-new-password";

  @Mock
  private BrokerUserRepository brokerUserRepository;
  @Mock
  private BrokerSessionRepository sessionRepository;
  @Mock
  private BrokerUserWriter brokerUserWriter;
  @Mock
  private AdminUserRepository adminUserRepository;
  @Mock
  private UserAccountRepository userAccountRepository;
  @Mock
  private BrokerAuthService brokerAuthService;
  @Mock
  private AdminSignInLimiter signInLimiter;
  @Mock
  private AuditService auditService;
  @Mock
  private Messaging messaging;
  @Spy
  private PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(4);
  @Spy
  private AdminUserValidator adminUserValidator = new AdminUserValidator();

  @InjectMocks
  private BrokerInviteService service;

  @BeforeEach
  void setUp() {
    service.clock = Clock.fixed(NOW, ZoneOffset.UTC);
    service.adminClientUrl = "https://admin.example.com/";
  }

  private BrokerUser saveEcho() {
    when(brokerUserRepository.save(any(BrokerUser.class))).thenAnswer(i -> {
      BrokerUser b = i.getArgument(0);
      if (b.getId() == null) {
        b.setId("new");
      }
      return b;
    });
    return null;
  }

  @Test
  void topLevelInviteStoresOnlyTheHashEmailsTheLinkAndAudits() {
    saveEcho();

    BrokerResponse response = service.inviteTopLevel("a1", new BrokerInviteRequest("Asha", "9876543210", " Asha@X.io "));

    ArgumentCaptor<BrokerUser> saved = ArgumentCaptor.forClass(BrokerUser.class);
    verify(brokerUserRepository).save(saved.capture());
    BrokerUser b = saved.getValue();
    assertThat(b.getEmail()).isEqualTo("asha@x.io");
    assertThat(b.getStatus()).isEqualTo(BrokerStatus.INVITED);
    assertThat(b.getAncestorIds()).isEmpty();
    assertThat(b.getParentBrokerId()).isNull();
    assertThat(b.getInvitedByType()).isEqualTo("ADMIN");
    assertThat(b.getInviteExpiresAt()).isEqualTo(NOW.plus(Duration.ofDays(7)));
    ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
    verify(messaging).sendEmail(eq("asha@x.io"), anyString(), body.capture(), anyMap());
    String token = body.getValue().replaceAll("(?s).*accept-invite\\?token=([^\"&<]+).*", "$1");
    assertThat(body.getValue()).contains("https://admin.example.com/broker/accept-invite?token=");
    assertThat(b.getInviteTokenHash()).isEqualTo(AdminCredentials.hashToken(token)).isNotEqualTo(token);
    assertThat(response.getStatus()).isEqualTo(BrokerStatus.INVITED);
    ArgumentCaptor<AuditEntry> audit = ArgumentCaptor.forClass(AuditEntry.class);
    verify(auditService).record(audit.capture());
    assertThat(audit.getValue().getAction()).isEqualTo("BROKER_INVITED");
    assertThat(audit.getValue().getActorType()).isEqualTo(AuditUserType.ADMIN);
    assertThat(audit.getValue().toString()).doesNotContain(token);
  }

  @Test
  void childInviteChainsAncestors() {
    saveEcho();
    BrokerUser mid = approved("mid", "mid@x.io");
    mid.setParentBrokerId("top");
    mid.setAncestorIds(List.of("top"));

    service.inviteChild(new BrokerAuthentication(mid, null), new BrokerInviteRequest("Kid", "9876543210", "kid@x.io"));

    ArgumentCaptor<BrokerUser> saved = ArgumentCaptor.forClass(BrokerUser.class);
    verify(brokerUserRepository).save(saved.capture());
    assertThat(saved.getValue().getParentBrokerId()).isEqualTo("mid");
    assertThat(saved.getValue().getAncestorIds()).containsExactly("top", "mid");
    assertThat(saved.getValue().getInvitedByType()).isEqualTo("BROKER");
    assertThat(saved.getValue().getInvitedById()).isEqualTo("mid");
  }

  @Test
  void aNonApprovedBrokerCannotInvite() {
    for (BrokerStatus s : new BrokerStatus[] {BrokerStatus.PENDING, BrokerStatus.SUSPENDED, BrokerStatus.REJECTED}) {
      BrokerUser b = approved("b", "b@x.io");
      b.setStatus(s);
      assertThatThrownBy(() -> service.inviteChild(new BrokerAuthentication(b, null),
          new BrokerInviteRequest("Kid", "9876543210", "kid@x.io")))
          .isInstanceOf(ValidationException.class).hasMessage("Only approved brokers can invite");
    }
    verify(brokerUserRepository, never()).save(any());
  }

  @Test
  void anExistingEmailIsRefusedWithOneMessageWhoeverOwnsIt() {
    when(brokerUserRepository.findByEmail("dup@x.io")).thenReturn(Optional.of(approved("o", "dup@x.io")));
    when(adminUserRepository.existsByEmail("adm@x.io")).thenReturn(true);
    when(userAccountRepository.findByEmail("shop@x.io")).thenReturn(Optional.of(new UserAccount()));

    for (String email : List.of("dup@x.io", "adm@x.io", "shop@x.io")) {
      assertThatThrownBy(() -> service.inviteTopLevel("a1", new BrokerInviteRequest("N", "9876543210", email)))
          .isInstanceOf(ValidationException.class).hasMessage("This email cannot be invited");
    }
    verify(brokerUserRepository, never()).save(any());
    verify(messaging, never()).sendEmail(anyString(), anyString(), anyString(), anyMap());
  }

  @Test
  void aBrokerInvitingAnExistingEmailSeesPlainSuccessAndNothingIsSentOrSaved() {
    BrokerUser mid = approved("mid", "mid@x.io");
    when(brokerUserRepository.findByEmail("dup@x.io")).thenReturn(Optional.of(approved("o", "dup@x.io")));
    when(adminUserRepository.existsByEmail("adm@x.io")).thenReturn(true);
    when(userAccountRepository.findByEmail("shop@x.io")).thenReturn(Optional.of(new UserAccount()));

    for (String email : List.of("dup@x.io", "adm@x.io", "shop@x.io")) {
      BrokerResponse r = service.inviteChild(new BrokerAuthentication(mid, null),
          new BrokerInviteRequest("N", "9876543210", email));
      assertThat(r.getStatus()).isEqualTo(BrokerStatus.INVITED);
      assertThat(r.getEmail()).isEqualTo(email);
    }
    verify(brokerUserRepository, never()).save(any());
    verify(messaging, never()).sendEmail(anyString(), anyString(), anyString(), anyMap());
  }

  @Test
  void aRacingDuplicateInsertForABrokerInviterAlsoLooksLikeSuccess() {
    when(brokerUserRepository.save(any())).thenThrow(new DuplicateKeyException("dup"));
    BrokerResponse r = service.inviteChild(new BrokerAuthentication(approved("mid", "mid@x.io"), null),
        new BrokerInviteRequest("N", "9876543210", "n@x.io"));
    assertThat(r.getStatus()).isEqualTo(BrokerStatus.INVITED);
  }

  @Test
  void aRacingDuplicateInsertGetsTheSameMessage() {
    when(brokerUserRepository.save(any())).thenThrow(new DuplicateKeyException("dup"));
    assertThatThrownBy(() -> service.inviteTopLevel("a1", new BrokerInviteRequest("N", "9876543210", "n@x.io")))
        .hasMessage("This email cannot be invited");
  }

  @Test
  void acceptingAnInviteSetsThePasswordOnceAndSignsIn() {
    BrokerUser invited = invited("tok");
    when(brokerUserRepository.findByInviteTokenHash(AdminCredentials.hashToken("tok"))).thenReturn(Optional.of(invited));
    when(brokerUserWriter.completeInvite(eq("i1"), eq(AdminCredentials.hashToken("tok")), anyString(), eq(NOW)))
        .thenReturn(true);
    BrokerLoginResponse login = new BrokerLoginResponse("t", NOW, null);
    when(brokerAuthService.startSession(any(BrokerUser.class))).thenReturn(login);

    assertThat(service.acceptInvite(new AcceptInviteRequest("tok", NEW_PASSWORD), IP)).isSameAs(login);

    ArgumentCaptor<BrokerUser> started = ArgumentCaptor.forClass(BrokerUser.class);
    verify(brokerAuthService).startSession(started.capture());
    assertThat(started.getValue().getStatus()).isEqualTo(BrokerStatus.PENDING);
    ArgumentCaptor<AuditEntry> audit = ArgumentCaptor.forClass(AuditEntry.class);
    verify(auditService).record(audit.capture());
    assertThat(audit.getValue().getAction()).isEqualTo("BROKER_INVITE_ACCEPTED");
  }

  @Test
  void usedExpiredVoidedAndUnknownInvitesAllFailWithOneMessage() {
    // used: the guarded write loses
    when(brokerUserRepository.findByInviteTokenHash(AdminCredentials.hashToken("used"))).thenReturn(Optional.of(invited("used")));
    when(brokerUserWriter.completeInvite(eq("i1"), eq(AdminCredentials.hashToken("used")), anyString(), any())).thenReturn(false);
    // expired
    BrokerUser old = invited("old");
    old.setInviteExpiresAt(NOW.minusSeconds(1));
    when(brokerUserRepository.findByInviteTokenHash(AdminCredentials.hashToken("old"))).thenReturn(Optional.of(old));
    // voided by resend or unknown: no row has that hash
    when(brokerUserRepository.findByInviteTokenHash(AdminCredentials.hashToken("voided"))).thenReturn(Optional.empty());

    for (String t : List.of("used", "old", "voided")) {
      assertThatThrownBy(() -> service.acceptInvite(new AcceptInviteRequest(t, NEW_PASSWORD), IP))
          .isInstanceOf(ValidationException.class).hasMessage("The invite link is invalid or has expired");
    }
    verify(brokerAuthService, never()).startSession(any());
  }

  @Test
  void resendGivesANewLinkVoidingTheOldOne() {
    BrokerUser invited = invited("tok");
    invited.setParentBrokerId("p1");
    when(brokerUserRepository.findById("i1")).thenReturn(Optional.of(invited));
    when(brokerUserWriter.setInviteToken(eq("i1"), anyString(), eq(NOW.plus(Duration.ofDays(7))), eq(NOW))).thenReturn(true);

    service.resendAsAdmin("i1", "a1");

    ArgumentCaptor<String> hash = ArgumentCaptor.forClass(String.class);
    verify(brokerUserWriter).setInviteToken(eq("i1"), hash.capture(), any(), any());
    assertThat(hash.getValue()).isNotEqualTo(AdminCredentials.hashToken("tok"));
    verify(messaging).sendEmail(eq("i@x.io"), anyString(), anyString(), anyMap());
  }

  @Test
  void aBrokerCanOnlyResendItsOwnDirectInvites() {
    BrokerUser stranger = invited("tok");
    stranger.setParentBrokerId("someone-else");
    when(brokerUserRepository.findById("i1")).thenReturn(Optional.of(stranger));

    assertThatThrownBy(() -> service.resendAsBroker(new BrokerAuthentication(approved("p1", "p@x.io"), null), "i1"))
        .isInstanceOf(ValidationException.class);
    verify(brokerUserWriter, never()).setInviteToken(anyString(), anyString(), any(), any());
  }

  @Test
  void forgotPasswordAnswersTheSameAndSendsNothingForUnknownEmails() {
    when(brokerUserRepository.findByEmail("nobody@x.io")).thenReturn(Optional.empty());
    service.forgotPassword(new BrokerForgotPasswordRequest("nobody@x.io"), IP);
    verify(messaging, never()).sendEmail(anyString(), anyString(), anyString(), anyMap());

    BrokerUser known = approved("b1", "b@x.io");
    known.setPasswordHash("hash");
    when(brokerUserRepository.findByEmail("b@x.io")).thenReturn(Optional.of(known));
    service.forgotPassword(new BrokerForgotPasswordRequest("b@x.io"), IP);
    verify(brokerUserWriter).startPasswordReset(eq("b1"), anyString(), eq(NOW.plus(Duration.ofHours(1))), eq(NOW));
    verify(messaging).sendEmail(eq("b@x.io"), anyString(), anyString(), anyMap());
  }

  @Test
  void aResetTokenWorksOnceAndSignsEverySessionOut() {
    BrokerUser b = approved("b1", "b@x.io");
    b.setResetTokenExpiresAt(NOW.plusSeconds(60));
    when(brokerUserRepository.findByResetTokenHash(AdminCredentials.hashToken("r"))).thenReturn(Optional.of(b));
    when(brokerUserWriter.completePasswordReset(eq("b1"), eq(AdminCredentials.hashToken("r")), anyString(), eq(NOW)))
        .thenReturn(true, false);

    service.completePasswordReset(new AdminResetPasswordRequest("r", NEW_PASSWORD), IP);
    verify(sessionRepository).deleteByBrokerId("b1");
    ArgumentCaptor<AuditEntry> audit = ArgumentCaptor.forClass(AuditEntry.class);
    verify(auditService).record(audit.capture());
    assertThat(audit.getValue().getAction()).isEqualTo("BROKER_PASSWORD_RESET_COMPLETED");

    assertThatThrownBy(() -> service.completePasswordReset(new AdminResetPasswordRequest("r", NEW_PASSWORD), IP))
        .isInstanceOf(ValidationException.class);
  }

  @Test
  void listInvitesReturnsOnlyDirectInvitedChildren() {
    BrokerUser kid = invited("t");
    BrokerUser done = approved("d", "d@x.io");
    when(brokerUserRepository.findByParentBrokerId("p1")).thenReturn(List.of(kid, done));

    assertThat(service.listInvites(new BrokerAuthentication(approved("p1", "p@x.io"), null)))
        .extracting(BrokerResponse::getId).containsExactly("i1");
  }

  private static BrokerUser approved(String id, String email) {
    return BrokerUser.builder().id(id).email(email).name("N").status(BrokerStatus.APPROVED)
        .ancestorIds(List.of()).build();
  }

  private static BrokerUser invited(String token) {
    return BrokerUser.builder().id("i1").email("i@x.io").name("Inv").status(BrokerStatus.INVITED)
        .ancestorIds(List.of()).inviteTokenHash(AdminCredentials.hashToken(token))
        .inviteExpiresAt(NOW.plus(Duration.ofDays(1))).build();
  }
}
