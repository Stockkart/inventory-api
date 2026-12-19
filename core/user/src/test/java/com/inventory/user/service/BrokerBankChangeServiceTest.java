package com.inventory.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.audit.AuditEntry;
import com.inventory.common.audit.AuditService;
import com.inventory.common.exception.ValidationException;
import com.inventory.common.tx.MongoTx;
import com.inventory.user.api.BrokerDirectory;
import com.inventory.user.api.port.BrokerWithdrawalPort;
import com.inventory.user.api.BrokerStatus;
import com.inventory.user.domain.model.BrokerBankChange;
import com.inventory.user.domain.model.BrokerUser;
import com.inventory.user.domain.repository.BrokerBankChangeRepository;
import com.inventory.user.domain.repository.BrokerBankChangeWriter;
import com.inventory.user.domain.repository.BrokerUserWriter;
import com.inventory.user.domain.repository.BrokerUserRepository;
import com.inventory.user.rest.dto.request.BankDetailsRequest;
import com.inventory.user.rest.dto.request.KycChangeRequest;
import com.inventory.user.rest.dto.response.BrokerBankChangeResponse;
import com.inventory.user.validation.BrokerKycValidator;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BrokerBankChangeServiceTest {

  @Mock private BrokerBankChangeRepository changes;
  @Mock private BrokerUserRepository brokers;
  @Mock private AuditService auditService;
  @Mock private BrokerDirectory directory;
  @Mock private BrokerBankChangeWriter changeWriter;
  @Mock private BrokerUserWriter brokerUserWriter;
  @Mock private BrokerWithdrawalPort withdrawalPort;
  @Mock private MongoTx mongoTx;
  @Spy private BrokerKycValidator validator = new BrokerKycValidator();
  @Spy private FieldCipher fieldCipher = new FieldCipher();
  @InjectMocks private BrokerBankChangeService service;

  private BrokerUser broker;

  @BeforeEach
  void setUp() {
    fieldCipher.dataKey = Base64.getEncoder().encodeToString(new byte[32]);
    broker = BrokerUser.builder().id("b1").email("b@x.io").name("B").status(BrokerStatus.APPROVED)
        .bankHolderName("Old Holder").bankName("Old Bank").bankAccountLast4("1111")
        .ifsc("SBIN0000001").address("Old Addr").qualification("Old Q").aadhaarLast4("3333").kycSubmittedAt(Instant.parse("2026-12-01T00:00:00Z")).build();
    broker.setAadhaarCipher(fieldCipher.encrypt("111122223333"));
    broker.setBankAccountCipher(fieldCipher.encrypt("501111111111"));
    when(changes.save(any(BrokerBankChange.class))).thenAnswer(inv -> {
      BrokerBankChange c = inv.getArgument(0);
      if (c.getId() == null) {
        c.setId("c1");
      }
      return c;
    });
    when(brokers.findById("b1")).thenReturn(Optional.of(broker));
    when(mongoTx.run(any(), any(), any(Supplier.class))).thenAnswer(inv -> {
      inTx = true;
      try {
        return ((Supplier<?>) inv.getArgument(2)).get();
      } finally {
        inTx = false;
      }
    });
    when(changeWriter.decide(anyString(), anyString(), any(), anyString(), any())).thenReturn(true);
  }

  private boolean inTx;

  private static BankDetailsRequest request() {
    return new BankDetailsRequest("New Holder", "New Bank", "501234556662", "hdfc0001234");
  }

  private static KycChangeRequest bankChange() {
    KycChangeRequest r = new KycChangeRequest();
    r.setBankHolderName("New Holder");
    r.setBankName("New Bank");
    r.setBankAccountNumber("501234556662");
    r.setIfsc("hdfc0001234");
    return r;
  }

  private BrokerBankChange saved() {
    ArgumentCaptor<BrokerBankChange> saved = ArgumentCaptor.forClass(BrokerBankChange.class);
    verify(changes).save(saved.capture());
    return saved.getValue();
  }

  private BrokerBankChange pendingChange() {
    BrokerBankChange pending = BrokerBankChange.builder().id("c1").brokerId("b1").status(BrokerBankChange.PENDING).build();
    when(changes.findById("c1")).thenReturn(Optional.of(pending));
    return pending;
  }

  @Test
  void anApprovedBrokersBankSubmitIsPendingAndTheLiveFieldsStay() {
    BrokerBankChangeResponse r = service.submit(new BrokerAuthentication(broker, null), request());

    BrokerBankChange c = saved();
    assertThat(c.getStatus()).isEqualTo(BrokerBankChange.PENDING);
    assertThat(c.getAccountCipher()).isNotBlank().doesNotContain("501234556662");
    assertThat(fieldCipher.decrypt(c.getAccountCipher())).isEqualTo("501234556662");
    assertThat(c.getAccountLast4()).isEqualTo("6662");
    assertThat(c.getIfsc()).isEqualTo("HDFC0001234");
    assertThat(c.getAddress()).isNull();
    assertThat(c.getAadhaarCipher()).isNull();
    verify(brokers, never()).save(any());
    assertThat(broker.getBankName()).isEqualTo("Old Bank");
    assertThat(r.getAccountMasked()).isEqualTo("••••6662");
    assertThat(r.getCurrentAccountMasked()).isEqualTo("••••1111");
    assertThat(r.toString()).doesNotContain("501234556662");
  }

  @Test
  void aNonBankChangeStoresAddressAndAadhaarEncryptedAndMasksBothInTheResponse() {
    KycChangeRequest r = new KycChangeRequest();
    r.setAddress(" New Addr ");
    r.setAadhaarNumber("1234 1234 1234");

    BrokerBankChangeResponse resp = service.submit(new BrokerAuthentication(broker, null), r);

    BrokerBankChange c = saved();
    assertThat(c.getAddress()).isEqualTo("New Addr");
    assertThat(c.getQualification()).isNull();
    assertThat(c.getAadhaarCipher()).doesNotContain("123412341234");
    assertThat(fieldCipher.decrypt(c.getAadhaarCipher())).isEqualTo("123412341234");
    assertThat(c.getAadhaarLast4()).isEqualTo("1234");
    assertThat(c.getAccountCipher()).isNull();
    assertThat(resp.getAddress()).isEqualTo("New Addr");
    assertThat(resp.getCurrentAddress()).isEqualTo("Old Addr");
    assertThat(resp.getAadhaarMasked()).isEqualTo("XXXX-XXXX-1234");
    assertThat(resp.getCurrentAadhaarMasked()).isEqualTo("XXXX-XXXX-3333");
    assertThat(resp.toString()).doesNotContain("123412341234").doesNotContain("111122223333");
    ArgumentCaptor<AuditEntry> audit = ArgumentCaptor.forClass(AuditEntry.class);
    verify(auditService).record(audit.capture());
    assertThat(audit.getValue().toString()).doesNotContain("New Addr").doesNotContain("1234123412");
  }

  @Test
  void aChangeThatMatchesTheLiveValuesIsRefusedAsNothingToChange() {
    KycChangeRequest same = new KycChangeRequest();
    same.setAddress("Old Addr");
    same.setQualification(" Old Q ");
    same.setAadhaarNumber("1111-2222-3333");
    same.setBankHolderName("Old Holder");
    same.setBankName("Old Bank");
    same.setBankAccountNumber("501111111111");
    same.setIfsc("sbin0000001");
    assertThatThrownBy(() -> service.submit(new BrokerAuthentication(broker, null), same))
        .isInstanceOf(ValidationException.class).hasMessage("Nothing to change");
    assertThatThrownBy(() -> service.submit(new BrokerAuthentication(broker, null), new KycChangeRequest()))
        .isInstanceOf(ValidationException.class).hasMessage("Nothing to change");
    verify(changes, never()).save(any());
  }

  @Test
  void unchangedFieldsAreDroppedSoOnlyTheRealChangeIsStored() {
    KycChangeRequest r = new KycChangeRequest();
    r.setAddress("Old Addr");
    r.setQualification("New Q");

    service.submit(new BrokerAuthentication(broker, null), r);

    BrokerBankChange c = saved();
    assertThat(c.getAddress()).isNull();
    assertThat(c.getQualification()).isEqualTo("New Q");
  }

  @Test
  void bankFieldsAreAllOrNone() {
    KycChangeRequest r = bankChange();
    r.setIfsc(null);
    assertThatThrownBy(() -> service.submit(new BrokerAuthentication(broker, null), r))
        .isInstanceOf(ValidationException.class).hasMessageContaining("IFSC");
    verify(changes, never()).save(any());
  }

  @Test
  void aSecondSubmitReplacesThePendingOneAndClearsFieldsItNoLongerAsksFor() {
    BrokerBankChange pending = BrokerBankChange.builder().id("c0").brokerId("b1").status(BrokerBankChange.PENDING)
        .bankName("Earlier").address("Earlier addr").build();
    when(changes.findByBrokerIdAndStatus("b1", BrokerBankChange.PENDING)).thenReturn(Optional.of(pending));

    service.submit(new BrokerAuthentication(broker, null), request());

    BrokerBankChange c = saved();
    assertThat(c.getId()).isEqualTo("c0");
    assertThat(c.getBankName()).isEqualTo("New Bank");
    assertThat(c.getAddress()).isNull();
  }

  @Test
  void eachChangedFieldIsValidatedWithTheKycRules() {
    String[][] bad = {{"address", " "}, {"qualification", " "}, {"aadhaar", "12"}, {"account", "12"}, {"ifsc", "nope"},
        {"holder", " "}, {"bank", " "}};
    String[] message = {"Address", "Qualification", "Aadhaar", "account", "IFSC", "holder", "Bank name"};
    for (int i = 0; i < bad.length; i++) {
      KycChangeRequest r = bankChange();
      switch (bad[i][0]) {
        case "address" -> r.setAddress(bad[i][1]);
        case "qualification" -> r.setQualification(bad[i][1]);
        case "aadhaar" -> r.setAadhaarNumber(bad[i][1]);
        case "account" -> r.setBankAccountNumber(bad[i][1]);
        case "ifsc" -> r.setIfsc(bad[i][1]);
        case "holder" -> r.setBankHolderName(bad[i][1]);
        default -> r.setBankName(bad[i][1]);
      }
      String expected = message[i];
      assertThatThrownBy(() -> service.submit(new BrokerAuthentication(broker, null), r))
          .isInstanceOf(ValidationException.class).hasMessageContaining(expected);
    }
    verify(changes, never()).save(any());
  }

  @Test
  void aBrokerThatIsNotApprovedOrSuspendedCannotSubmit() {
    broker.setStatus(BrokerStatus.PENDING);
    assertThatThrownBy(() -> service.submit(new BrokerAuthentication(broker, null), bankChange()))
        .isInstanceOf(ValidationException.class);
    verify(changes, never()).save(any());
  }

  @Test
  void anApprovedBrokerWithoutKycIsToldToSubmitItFirst() {
    broker.setKycSubmittedAt(null);
    assertThatThrownBy(() -> service.submit(new BrokerAuthentication(broker, null), bankChange()))
        .isInstanceOf(ValidationException.class).hasMessage("Submit your KYC first");
    verify(changes, never()).save(any());
  }

  @Test
  void approvingABankChangeAppliesOnlyTheRequestedFieldsViaTheConditionalWriter() {
    BrokerBankChange pending = pendingChange();
    pending.setHolderName("New Holder");
    pending.setBankName("New Bank");
    pending.setAccountCipher("newCipher");
    pending.setAccountLast4("6662");
    pending.setIfsc("HDFC0001234");
    when(brokerUserWriter.applyKycChange(eq("b1"), any(BrokerBankChange.class), any())).thenReturn(true);

    service.approve("admin1", "c1");

    verify(brokerUserWriter).applyKycChange(eq("b1"), eq(pending), any());
    verify(changeWriter).decide(eq("c1"), eq(BrokerBankChange.APPROVED), isNull(), eq("admin1"), any());
    verify(mongoTx).run(eq(MongoTx.BROKER_BANK_CHANGE), eq("b1"), any(Supplier.class));
    ArgumentCaptor<AuditEntry> audit = ArgumentCaptor.forClass(AuditEntry.class);
    verify(auditService).record(audit.capture());
    assertThat(audit.getValue().getAction()).isEqualTo("BROKER_BANK_CHANGE_APPROVED");
    assertThat(audit.getValue().toString()).doesNotContain("newCipher").doesNotContain("New Bank");
    verify(directory).notify(eq("b1"), anyString(), anyString());
  }

  @Test
  void aNonBankChangeIsApprovedEvenWhileAWithdrawalIsOpen() {
    BrokerBankChange pending = pendingChange();
    pending.setAddress("New Addr");
    when(withdrawalPort.hasOpenRequest("b1")).thenReturn(true);
    when(brokerUserWriter.applyKycChange(eq("b1"), any(BrokerBankChange.class), any())).thenReturn(true);

    service.approve("admin1", "c1");

    verify(withdrawalPort, never()).hasOpenRequest(anyString());
    verify(brokerUserWriter).applyKycChange(eq("b1"), eq(pending), any());
    verify(changeWriter).decide(eq("c1"), eq(BrokerBankChange.APPROVED), isNull(), eq("admin1"), any());
  }

  @Test
  void aBankChangeIsRefusedWhileAWithdrawalIsOpenAndTheCheckRunsInsideTheTransaction() {
    BrokerBankChange pending = pendingChange();
    pending.setAccountCipher("newCipher");
    boolean[] inside = {false};
    when(withdrawalPort.hasOpenRequest("b1")).thenAnswer(inv -> {
      inside[0] = inTx;
      return true;
    });

    assertThatThrownBy(() -> service.approve("admin1", "c1")).isInstanceOf(ValidationException.class)
        .hasMessage("A withdrawal request is open; decide it first");
    assertThat(inside[0]).isTrue();
    verifyNoInteractions(brokerUserWriter);
    verify(auditService, never()).record(any());
  }

  @Test
  void aBrokerWhoLeftApprovedOrSuspendedMeanwhileGetsNoWriteAndTheDecisionRollsBack() {
    BrokerBankChange pending = pendingChange();
    pending.setAddress("New Addr");
    when(brokerUserWriter.applyKycChange(eq("b1"), any(BrokerBankChange.class), any())).thenReturn(false);

    assertThatThrownBy(() -> service.approve("admin1", "c1")).isInstanceOf(ValidationException.class);
    verify(auditService, never()).record(any());
  }

  @Test
  void rejectKeepsTheOldDetailsAndNeedsAReason() {
    BrokerBankChange pending = pendingChange();
    pending.setAddress("New Addr");
    assertThatThrownBy(() -> service.reject("admin1", "c1", " ")).isInstanceOf(ValidationException.class);

    service.reject("admin1", "c1", "name mismatch");

    verify(changeWriter).decide(eq("c1"), eq(BrokerBankChange.REJECTED), eq("name mismatch"), eq("admin1"), any());
    assertThat(broker.getAddress()).isEqualTo("Old Addr");
    verifyNoInteractions(brokerUserWriter);
  }

  @Test
  void aDecidedChangeCannotBeDecidedAgain() {
    BrokerBankChange done = BrokerBankChange.builder().id("c1").brokerId("b1").status(BrokerBankChange.APPROVED).build();
    when(changes.findById("c1")).thenReturn(Optional.of(done));

    assertThatThrownBy(() -> service.approve("admin1", "c1")).isInstanceOf(ValidationException.class)
        .hasMessageContaining("already decided");
    assertThatThrownBy(() -> service.reject("admin1", "c1", "x")).isInstanceOf(ValidationException.class);
    verifyNoInteractions(brokerUserWriter);
  }

  @Test
  void aChangeDecidedByAnotherAdminMeanwhileIsNotAppliedTwice() {
    pendingChange();
    when(changeWriter.decide(anyString(), anyString(), any(), anyString(), any())).thenReturn(false);

    assertThatThrownBy(() -> service.approve("admin1", "c1")).hasMessageContaining("already decided");
    assertThatThrownBy(() -> service.reject("admin1", "c1", "x")).hasMessageContaining("already decided");
    verifyNoInteractions(brokerUserWriter);
    verify(auditService, never()).record(any());
  }

  @Test
  void pendingListNamesTheBrokerAndShowsOnlyMaskedValues() {
    when(changes.findByStatusOrderByRequestedAtAsc(BrokerBankChange.PENDING)).thenReturn(List.of(
        BrokerBankChange.builder().id("c1").brokerId("b1").status(BrokerBankChange.PENDING).accountCipher("secret")
            .accountLast4("6662").bankName("New Bank").aadhaarCipher("aadhaarSecret").aadhaarLast4("1234").build()));
    when(brokers.findAllById(any())).thenReturn(List.of(broker));

    var list = service.list(BrokerBankChange.PENDING);

    assertThat(list).hasSize(1);
    assertThat(list.get(0).getBrokerName()).isEqualTo("B");
    assertThat(list.get(0).getAccountMasked()).isEqualTo("••••6662");
    assertThat(list.get(0).getCurrentAccountMasked()).isEqualTo("••••1111");
    assertThat(list.get(0).getAadhaarMasked()).isEqualTo("XXXX-XXXX-1234");
    assertThat(list.toString()).doesNotContain("secret").doesNotContain("aadhaarSecret");
  }
}
