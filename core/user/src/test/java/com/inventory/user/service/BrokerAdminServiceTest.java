package com.inventory.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.audit.AuditEntry;
import com.inventory.common.audit.AuditService;
import com.inventory.common.audit.AuditUserType;
import com.inventory.common.exception.ValidationException;
import com.inventory.user.api.BrokerStatus;
import com.inventory.user.domain.model.BrokerUser;
import com.inventory.user.domain.repository.BrokerUserRepository;
import com.inventory.user.domain.repository.BrokerUserWriter;
import com.inventory.user.rest.dto.response.BrokerKycRevealResponse;
import com.inventory.user.rest.dto.response.BrokerResponse;
import com.inventory.user.validation.AdminUserValidator;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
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

@ExtendWith(MockitoExtension.class)
class BrokerAdminServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-09T06:00:00Z");

  @Mock
  private BrokerUserRepository brokerUserRepository;
  @Mock
  private AuditService auditService;
  @Mock
  private BrokerUserWriter brokerUserWriter;
  @Spy
  private FieldCipher fieldCipher = new FieldCipher();
  @Spy
  private AdminUserValidator adminUserValidator = new AdminUserValidator();

  @InjectMocks
  private BrokerAdminService service;

  @BeforeEach
  void setUp() {
    service.clock = Clock.fixed(NOW, ZoneOffset.UTC);
    fieldCipher.dataKey = Base64.getEncoder().encodeToString(new byte[32]);
  }

  @Test
  void aBrokerWithoutKycCanBeApproved() {
    when(brokerUserRepository.findById("b1")).thenReturn(Optional.of(broker("b1", BrokerStatus.PENDING, null, false)));
    when(brokerUserWriter.transitionStatus("b1", BrokerStatus.PENDING, BrokerStatus.APPROVED, null, NOW, "a1"))
        .thenReturn(true);
    assertThat(service.approve("b1", "a1").getStatus()).isEqualTo(BrokerStatus.APPROVED);
  }

  @Test
  void approvingAChildWhoseParentIsNotApprovedFails() {
    BrokerUser child = broker("c1", BrokerStatus.PENDING, "p1", true);
    when(brokerUserRepository.findById("c1")).thenReturn(Optional.of(child));
    when(brokerUserRepository.findById("p1")).thenReturn(Optional.of(broker("p1", BrokerStatus.PENDING, null, true)));
    assertThatThrownBy(() -> service.approve("c1", "a1")).isInstanceOf(ValidationException.class)
        .hasMessageContaining("parent");
    verifyNoInteractions(brokerUserWriter);
  }

  @Test
  void aChildOfASuspendedParentCanBeApprovedButNotOneOfARejectedParent() {
    allowWrites();
    when(brokerUserRepository.findById("c1")).thenReturn(Optional.of(broker("c1", BrokerStatus.PENDING, "p1", true)));
    when(brokerUserRepository.findById("p1")).thenReturn(Optional.of(broker("p1", BrokerStatus.SUSPENDED, null, true)));
    assertThat(service.approve("c1", "a1").getStatus()).isEqualTo(BrokerStatus.APPROVED);

    when(brokerUserRepository.findById("c2")).thenReturn(Optional.of(broker("c2", BrokerStatus.PENDING, "p2", true)));
    when(brokerUserRepository.findById("p2")).thenReturn(Optional.of(broker("p2", BrokerStatus.REJECTED, null, true)));
    assertThatThrownBy(() -> service.approve("c2", "a1")).hasMessageContaining("parent");
  }

  @Test
  void approveWorksForPendingWithKycAndApprovedParentAndAudits() {
    BrokerUser child = broker("c1", BrokerStatus.PENDING, "p1", true);
    when(brokerUserRepository.findById("c1")).thenReturn(Optional.of(child));
    when(brokerUserRepository.findById("p1")).thenReturn(Optional.of(broker("p1", BrokerStatus.APPROVED, null, true)));
    allowWrites();

    BrokerResponse r = service.approve("c1", "a1");

    assertThat(r.getStatus()).isEqualTo(BrokerStatus.APPROVED);
    assertThat(child.getApprovedByAdminId()).isEqualTo("a1");
    assertThat(child.getApprovedAt()).isEqualTo(NOW);
    ArgumentCaptor<AuditEntry> audit = ArgumentCaptor.forClass(AuditEntry.class);
    verify(auditService).record(audit.capture());
    assertThat(audit.getValue().getAction()).isEqualTo("BROKER_APPROVED");
    assertThat(audit.getValue().getActorType()).isEqualTo(AuditUserType.ADMIN);
    assertThat(audit.getValue().getActorUserId()).isEqualTo("a1");
  }

  @Test
  void rejectNeedsAReasonAndAPendingBroker() {
    BrokerUser pending = broker("b1", BrokerStatus.PENDING, null, true);
    when(brokerUserRepository.findById("b1")).thenReturn(Optional.of(pending));
    assertThatThrownBy(() -> service.reject("b1", " ", "a1")).isInstanceOf(ValidationException.class);

    allowWrites();
    BrokerResponse r = service.reject("b1", "KYC mismatch", "a1");
    assertThat(r.getStatus()).isEqualTo(BrokerStatus.REJECTED);
    assertThat(r.getStatusReason()).isEqualTo("KYC mismatch");

    when(brokerUserRepository.findById("b2")).thenReturn(Optional.of(broker("b2", BrokerStatus.APPROVED, null, true)));
    assertThatThrownBy(() -> service.reject("b2", "why", "a1")).isInstanceOf(ValidationException.class);
  }

  @Test
  void withdrawInviteRejectsAnInvitedBrokerOnlyAndAudits() {
    when(brokerUserRepository.findById("b1")).thenReturn(Optional.of(broker("b1", BrokerStatus.INVITED, null, false)));
    assertThatThrownBy(() -> service.withdrawInvite("b1", " ", "a1")).isInstanceOf(ValidationException.class);

    allowWrites();
    BrokerResponse r = service.withdrawInvite("b1", "Wrong email", "a1");
    assertThat(r.getStatus()).isEqualTo(BrokerStatus.REJECTED);
    assertThat(r.getStatusReason()).isEqualTo("Wrong email");
    ArgumentCaptor<AuditEntry> audit = ArgumentCaptor.forClass(AuditEntry.class);
    verify(auditService).record(audit.capture());
    assertThat(audit.getValue().getAction()).isEqualTo("BROKER_INVITE_WITHDRAWN");

    when(brokerUserRepository.findById("b2")).thenReturn(Optional.of(broker("b2", BrokerStatus.PENDING, null, true)));
    assertThatThrownBy(() -> service.withdrawInvite("b2", "why", "a1")).isInstanceOf(ValidationException.class);
  }

  @Test
  void suspendAndReinstateChangeStatusAndAudit() {
    BrokerUser b = broker("b1", BrokerStatus.APPROVED, null, true);
    when(brokerUserRepository.findById("b1")).thenReturn(Optional.of(b));
    allowWrites();

    assertThat(service.suspend("b1", "fraud check", "a1").getStatus()).isEqualTo(BrokerStatus.SUSPENDED);
    assertThat(service.reinstate("b1", "cleared", "a1").getStatus()).isEqualTo(BrokerStatus.APPROVED);
    ArgumentCaptor<AuditEntry> audit = ArgumentCaptor.forClass(AuditEntry.class);
    verify(auditService, org.mockito.Mockito.times(2)).record(audit.capture());
    assertThat(audit.getAllValues()).extracting(AuditEntry::getAction)
        .containsExactly("BROKER_SUSPENDED", "BROKER_REINSTATED");
    assertThatThrownBy(() -> service.reinstate("b1", "again", "a1")).isInstanceOf(ValidationException.class);
  }

  @Test
  void blockingWithdrawalsNeedsAReason() {
    BrokerUser b = broker("b1", BrokerStatus.APPROVED, null, true);
    when(brokerUserRepository.findById("b1")).thenReturn(Optional.of(b));
    allowWrites();
    assertThatThrownBy(() -> service.setWithdrawalsBlocked("b1", true, null, "a1")).isInstanceOf(ValidationException.class);
    assertThat(service.setWithdrawalsBlocked("b1", true, "dispute", "a1").isWithdrawalsBlocked()).isTrue();
    assertThat(service.setWithdrawalsBlocked("b1", false, null, "a1").isWithdrawalsBlocked()).isFalse();
  }

  @Test
  void revealReturnsPlainValuesAndAuditsWithoutThem() {
    BrokerUser b = broker("b1", BrokerStatus.PENDING, null, true);
    b.setAadhaarCipher(fieldCipher.encrypt("123412341234"));
    b.setBankAccountCipher(fieldCipher.encrypt("5012345566621"));
    when(brokerUserRepository.findById("b1")).thenReturn(Optional.of(b));

    BrokerKycRevealResponse r = service.revealKyc("b1", "a1");

    assertThat(r.getAadhaarNumber()).isEqualTo("123412341234");
    assertThat(r.getBankAccountNumber()).isEqualTo("5012345566621");
    ArgumentCaptor<AuditEntry> audit = ArgumentCaptor.forClass(AuditEntry.class);
    verify(auditService).record(audit.capture());
    assertThat(audit.getValue().getAction()).isEqualTo("BROKER_KYC_REVEALED");
    assertThat(audit.getValue().toString()).doesNotContain("123412341234").doesNotContain("5012345566621");
  }

  @Test
  void listIsMasked() {
    BrokerUser b = broker("b1", BrokerStatus.PENDING, null, true);
    b.setAadhaarCipher("C");
    b.setAadhaarLast4("1234");
    when(brokerUserRepository.findByStatus(BrokerStatus.PENDING)).thenReturn(List.of(b));
    assertThat(service.list(BrokerStatus.PENDING).get(0).getKyc().getAadhaarMasked()).isEqualTo("XXXX-XXXX-1234");
  }

  private void allowWrites() {
    lenient().when(brokerUserWriter.transitionStatus(anyString(), any(), any(), any(), any(), any())).thenReturn(true);
    lenient().when(brokerUserWriter.setWithdrawalsBlocked(anyString(), anyBoolean(), any(), any())).thenReturn(true);
  }

  @Test
  void aStatusChangedByAnotherRequestIsNotOverwrittenAndNotAudited() {
    when(brokerUserRepository.findById("b1")).thenReturn(Optional.of(broker("b1", BrokerStatus.APPROVED, null, true)));
    when(brokerUserWriter.transitionStatus("b1", BrokerStatus.APPROVED, BrokerStatus.SUSPENDED, "fraud", NOW, null))
        .thenReturn(false);

    assertThatThrownBy(() -> service.suspend("b1", "fraud", "a1")).isInstanceOf(ValidationException.class)
        .hasMessageContaining("changed");
    verify(auditService, never()).record(any());
  }

  private static BrokerUser broker(String id, BrokerStatus status, String parent, boolean kyc) {
    return BrokerUser.builder().id(id).email(id + "@x.io").name(id).status(status).parentBrokerId(parent)
        .kycSubmittedAt(kyc ? NOW.minusSeconds(60) : null).build();
  }
}
