package com.inventory.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.audit.AuditEntry;
import com.inventory.common.audit.AuditService;
import com.inventory.common.exception.ValidationException;
import com.inventory.user.api.BrokerStatus;
import com.inventory.user.domain.model.BrokerUser;
import com.inventory.user.domain.repository.BrokerUserRepository;
import com.inventory.user.rest.dto.request.BankDetailsRequest;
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
  private BrokerUserRepository brokerUserRepository;
  @Mock
  private AuditService auditService;
  @Spy
  private BrokerKycValidator validator = new BrokerKycValidator();
  @Spy
  private FieldCipher fieldCipher = new FieldCipher();

  @Mock
  private BrokerBankChangeService bankChangeService;

  @InjectMocks
  private BrokerKycService service;

  @BeforeEach
  void setUp() {
    service.clock = Clock.fixed(NOW, ZoneOffset.UTC);
    fieldCipher.dataKey = Base64.getEncoder().encodeToString(new byte[32]);
  }

  @Test
  void validSubmitStoresCipherAndLast4NeverThePlainDigitsAndReturnsMasks() {
    when(brokerUserRepository.save(any(BrokerUser.class))).thenAnswer(i -> i.getArgument(0));
    BrokerUser b = broker(BrokerStatus.PENDING);

    BrokerResponse response = service.submit(new BrokerAuthentication(b, null),
        new BrokerKycRequest("12 Main Rd", "B.Com", "1234 1234 1234", "Asha K", "HDFC Bank", "5012345566621", "hdfc0001234"));

    ArgumentCaptor<BrokerUser> saved = ArgumentCaptor.forClass(BrokerUser.class);
    verify(brokerUserRepository).save(saved.capture());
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
  void invalidInputAndNonPendingBrokersAreRefusedWithoutSaving() {
    BrokerKycRequest bad = BrokerKycValidatorTest.valid();
    bad.setAadhaarNumber("1");
    assertThatThrownBy(() -> service.submit(new BrokerAuthentication(broker(BrokerStatus.PENDING), null), bad))
        .hasMessageContaining("Aadhaar");

    for (BrokerStatus s : new BrokerStatus[] {BrokerStatus.INVITED, BrokerStatus.REJECTED, BrokerStatus.SUSPENDED}) {
      assertThatThrownBy(() -> service.submit(new BrokerAuthentication(broker(s), null), BrokerKycValidatorTest.valid()))
          .isInstanceOf(ValidationException.class);
    }
    verify(brokerUserRepository, never()).save(any());
  }

  @Test
  void anApprovedBrokersSubmitBecomesAPendingBankChangeAndTouchesNoLiveField() {
    BrokerUser approved = broker(BrokerStatus.APPROVED);
    BrokerAuthentication auth = new BrokerAuthentication(approved, null);
    BrokerKycRequest request = BrokerKycValidatorTest.valid();

    BrokerResponse response = service.submit(auth, request);

    ArgumentCaptor<BankDetailsRequest> bank = ArgumentCaptor.forClass(BankDetailsRequest.class);
    verify(bankChangeService).submit(org.mockito.ArgumentMatchers.eq(auth), bank.capture());
    assertThat(bank.getValue().getBankName()).isEqualTo(request.getBankName());
    assertThat(bank.getValue().getBankAccountNumber()).isEqualTo(request.getBankAccountNumber());
    verify(brokerUserRepository, never()).save(any());
    assertThat(response.getId()).isEqualTo("b1");
  }

  private static BrokerUser broker(BrokerStatus status) {
    return BrokerUser.builder().id("b1").email("b@x.io").name("B").status(status).build();
  }
}
