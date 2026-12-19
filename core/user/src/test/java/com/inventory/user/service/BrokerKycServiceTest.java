package com.inventory.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.audit.AuditEntry;
import com.inventory.common.audit.AuditService;
import com.inventory.common.exception.ValidationException;
import com.inventory.user.api.BrokerStatus;
import com.inventory.user.domain.model.BrokerUser;
import com.inventory.user.domain.repository.BrokerUserWriter;
import com.inventory.user.rest.dto.request.BrokerKycRequest;
import com.inventory.user.rest.dto.response.BrokerResponse;
import com.inventory.user.validation.BrokerKycValidator;
import com.inventory.user.validation.BrokerKycValidatorTest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class BrokerKycServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-09T06:00:00Z");

  @Mock
  private AuditService auditService;
  @Mock
  private BrokerUserWriter brokerUserWriter;
  @Spy
  private BrokerKycValidator validator = new BrokerKycValidator();
  @Spy
  private FieldCipher fieldCipher = new FieldCipher();


  @InjectMocks
  private BrokerKycService service;

  @BeforeEach
  void setUp() {
    service.clock = Clock.fixed(NOW, ZoneOffset.UTC);
    fieldCipher.dataKey = Base64.getEncoder().encodeToString(new byte[32]);
  }

  @Test
  void validSubmitStoresCipherAndLast4NeverThePlainDigitsAndReturnsMasks() {
    when(brokerUserWriter.submitKyc(any(BrokerUser.class), any())).thenReturn(true);
    BrokerUser b = broker(BrokerStatus.PENDING);

    BrokerResponse response = service.submit(new BrokerAuthentication(b, null),
        new BrokerKycRequest("12 Main Rd", "B.Com", "1234 1234 1234", "Asha K", "HDFC Bank", "5012345566621", "hdfc0001234"));

    ArgumentCaptor<BrokerUser> saved = ArgumentCaptor.forClass(BrokerUser.class);
    verify(brokerUserWriter).submitKyc(saved.capture(), eq(NOW));
    BrokerUser s = saved.getValue();
    assertThat(s.getAadhaarLast4()).isEqualTo("1234");
    assertThat(s.getBankAccountLast4()).isEqualTo("6621");
    assertThat(s.getIfsc()).isEqualTo("HDFC0001234");
    assertThat(s.getKycSubmittedAt()).isEqualTo(NOW);
    assertThat(s.getStatus()).isEqualTo(BrokerStatus.PENDING);
    assertThat(fieldCipher.decrypt(s.getAadhaarCipher())).isEqualTo("123412341234");
    assertThat(fieldCipher.decrypt(s.getBankAccountCipher())).isEqualTo("5012345566621");
    assertThat(s.toString()).doesNotContain("123412341234").doesNotContain("5012345566621");
    assertThat(response.getKyc().getAadhaarMasked()).isEqualTo("XXXX-XXXX-1234");
    assertThat(response.getKyc().getBankAccountMasked()).isEqualTo("••••6621");
    ArgumentCaptor<AuditEntry> audit = ArgumentCaptor.forClass(AuditEntry.class);
    verify(auditService).record(audit.capture());
    assertThat(audit.getValue().getAction()).isEqualTo("BROKER_KYC_SUBMITTED");
    assertThat(audit.getValue().toString()).doesNotContain("1234123412").doesNotContain("50123455");
  }

  @Test
  void anApprovedOrSuspendedBrokerWithoutKycCanSubmitItLater() {
    when(brokerUserWriter.submitKyc(any(BrokerUser.class), any())).thenReturn(true);
    for (BrokerStatus s : new BrokerStatus[] {BrokerStatus.APPROVED, BrokerStatus.SUSPENDED}) {
      BrokerResponse r = service.submit(new BrokerAuthentication(broker(s), null), BrokerKycValidatorTest.valid());
      assertThat(r.getStatus()).isEqualTo(s);
      assertThat(r.getKyc().getSubmittedAt()).isEqualTo(NOW);
    }
  }

  @Test
  void invalidInputAndClosedStatusesAreRefusedWithoutSaving() {
    BrokerKycRequest bad = BrokerKycValidatorTest.valid();
    bad.setAadhaarNumber("1");
    assertThatThrownBy(() -> service.submit(new BrokerAuthentication(broker(BrokerStatus.PENDING), null), bad))
        .hasMessageContaining("Aadhaar");

    for (BrokerStatus s : new BrokerStatus[] {BrokerStatus.INVITED, BrokerStatus.REJECTED}) {
      assertThatThrownBy(() -> service.submit(new BrokerAuthentication(broker(s), null), BrokerKycValidatorTest.valid()))
          .isInstanceOf(ValidationException.class).hasMessageContaining("current status");
    }
    verifyNoInteractions(brokerUserWriter);
  }

  @Test
  void aBrokerApprovedMeanwhileKeepsItsDetailsAndNothingIsAudited() {
    when(brokerUserWriter.submitKyc(any(BrokerUser.class), any())).thenReturn(false);
    assertThatThrownBy(() -> service.submit(new BrokerAuthentication(broker(BrokerStatus.PENDING), null),
        BrokerKycValidatorTest.valid())).isInstanceOf(ValidationException.class).hasMessageContaining("changed");
    verify(auditService, never()).record(any());
  }

  @Test
  void alreadySubmittedDetailsAreLockedForPendingAndApprovedBrokers() {
    BrokerUser pending = broker(BrokerStatus.PENDING);
    pending.setKycSubmittedAt(NOW);
    assertThatThrownBy(() -> service.submit(new BrokerAuthentication(pending, null), BrokerKycValidatorTest.valid()))
        .isInstanceOf(ValidationException.class)
        .hasMessage("Your details are already submitted. Ask for a change after approval.");
    for (BrokerStatus s : new BrokerStatus[] {BrokerStatus.APPROVED, BrokerStatus.SUSPENDED}) {
      BrokerUser b = broker(s);
      b.setKycSubmittedAt(NOW);
      assertThatThrownBy(() -> service.submit(new BrokerAuthentication(b, null), BrokerKycValidatorTest.valid()))
          .isInstanceOf(ValidationException.class).hasMessageContaining("change request");
    }
    verifyNoInteractions(brokerUserWriter);
  }

  private static BrokerUser broker(BrokerStatus status) {
    return BrokerUser.builder().id("b1").email("b@x.io").name("B").status(status).build();
  }
}
