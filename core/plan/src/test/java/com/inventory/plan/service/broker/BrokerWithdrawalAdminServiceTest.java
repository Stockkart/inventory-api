package com.inventory.plan.service.broker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.audit.AuditEntry;
import com.inventory.common.audit.AuditService;
import com.inventory.common.exception.ValidationException;
import com.inventory.common.tx.MongoTx;
import com.inventory.plan.domain.model.BrokerLedgerRow;
import com.inventory.plan.domain.model.BrokerRowKind;
import com.inventory.plan.domain.model.BrokerWithdrawal;
import com.inventory.plan.domain.model.BrokerWithdrawalStatus;
import com.inventory.plan.domain.repository.BrokerLedgerRepository;
import com.inventory.plan.domain.repository.BrokerWithdrawalRepository;
import com.inventory.plan.domain.repository.BrokerWithdrawalWriter;
import com.inventory.plan.mapper.BrokerWithdrawalMapper;
import com.inventory.plan.rest.dto.request.BrokerWithdrawalPayRequest;
import com.inventory.plan.rest.dto.response.BrokerBankRevealResponse;
import com.inventory.user.api.BrokerDirectory;
import com.inventory.user.api.BrokerDirectory.BankSnapshot;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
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
import org.springframework.dao.DuplicateKeyException;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BrokerWithdrawalAdminServiceTest {

  @Mock private BrokerWithdrawalRepository withdrawals;
  @Mock private BrokerWithdrawalWriter writer;
  @Mock private BrokerLedgerRepository ledger;
  @Mock private BrokerDirectory directory;
  @Mock private MongoTx mongoTx;
  @Mock private AuditService auditService;
  @Spy private BrokerWithdrawalMapper mapper = Mappers.getMapper(BrokerWithdrawalMapper.class);
  @InjectMocks private BrokerWithdrawalAdminService service;

  private BrokerWithdrawal open;

  @BeforeEach
  @SuppressWarnings("unchecked")
  void setUp() {
    when(mongoTx.run(any(), any(), any(Supplier.class))).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(2)).get());
    open = BrokerWithdrawal.builder().id("w1").brokerId("b").amount(new BigDecimal("5000.00"))
        .status(BrokerWithdrawalStatus.OPEN).holdRowId("hold1").build();
    when(writer.markPaid(anyString(), anyString(), anyString(), any())).thenReturn(open);
    when(writer.markRejected(anyString(), anyString(), anyString(), any())).thenReturn(open);
  }

  private static BrokerWithdrawalPayRequest pay(String utr) {
    return new BrokerWithdrawalPayRequest(utr, "paid by neft");
  }

  @Test
  void payInsertsAPaidFollowUpOnTheHoldWithPositiveAmountAndAudits() {
    service.pay("admin1", "w1", pay(" utr1234567 "));

    verify(writer).markPaid(org.mockito.ArgumentMatchers.eq("w1"), org.mockito.ArgumentMatchers.eq("UTR1234567"),
        org.mockito.ArgumentMatchers.eq("admin1"), any());
    ArgumentCaptor<BrokerLedgerRow> row = ArgumentCaptor.forClass(BrokerLedgerRow.class);
    verify(ledger).insert(row.capture());
    assertThat(row.getValue().getKind()).isEqualTo(BrokerRowKind.WITHDRAWAL_PAID);
    assertThat(row.getValue().getRefRowId()).isEqualTo("hold1");
    assertThat(row.getValue().getStep()).isEqualTo(BrokerLedgerRow.STEP_WITHDRAWAL_DECISION);
    assertThat(row.getValue().getAmount()).isEqualByComparingTo("5000.00");
    assertThat(row.getValue().getBrokerId()).isEqualTo("b");
    ArgumentCaptor<AuditEntry> audit = ArgumentCaptor.forClass(AuditEntry.class);
    verify(auditService).record(audit.capture());
    assertThat(audit.getValue().getAction()).isEqualTo("BROKER_WITHDRAWAL_PAID");
    verify(directory).notify(org.mockito.ArgumentMatchers.eq("b"), anyString(), anyString());
  }

  @Test
  void aBadUtrIsRefusedBeforeAnythingIsWritten() {
    for (String bad : new String[] {null, "", "ABC12", "has space1", "UTR-1234", "A".repeat(41)}) {
      assertThatThrownBy(() -> service.pay("admin1", "w1", pay(bad))).isInstanceOf(ValidationException.class);
    }
    verify(writer, never()).markPaid(anyString(), anyString(), anyString(), any());
    verify(ledger, never()).insert(any(BrokerLedgerRow.class));
  }

  @Test
  void aUtrUsedByAnotherRequestIsRefusedAndNoLedgerRowIsWritten() {
    when(writer.markPaid(anyString(), anyString(), anyString(), any())).thenThrow(new DuplicateKeyException("utr"));

    assertThatThrownBy(() -> service.pay("admin1", "w1", pay("UTR1234567")))
        .isInstanceOf(ValidationException.class).hasMessageContaining("UTR");
    verify(ledger, never()).insert(any(BrokerLedgerRow.class));
    verify(auditService, never()).record(any());
  }

  @Test
  void payingARequestAlreadyDecidedIsRefused() {
    when(writer.markPaid(anyString(), anyString(), anyString(), any())).thenReturn(null);

    assertThatThrownBy(() -> service.pay("admin1", "w1", pay("UTR1234567")))
        .isInstanceOf(ValidationException.class).hasMessage("This request was already decided");
    verify(ledger, never()).insert(any(BrokerLedgerRow.class));
  }

  @Test
  void rejectInsertsAReleasedFollowUpThatGivesTheAmountBack() {
    service.reject("admin1", "w1", "wrong IFSC");

    ArgumentCaptor<BrokerLedgerRow> row = ArgumentCaptor.forClass(BrokerLedgerRow.class);
    verify(ledger).insert(row.capture());
    assertThat(row.getValue().getKind()).isEqualTo(BrokerRowKind.WITHDRAWAL_RELEASED);
    assertThat(row.getValue().getRefRowId()).isEqualTo("hold1");
    assertThat(row.getValue().getAmount()).isEqualByComparingTo("5000.00");
    assertThat(row.getValue().getNote()).isEqualTo("wrong IFSC");
  }

  @Test
  void rejectNeedsAReason() {
    assertThatThrownBy(() -> service.reject("admin1", "w1", " ")).isInstanceOf(ValidationException.class);
    verify(writer, never()).markRejected(anyString(), anyString(), anyString(), any());
  }

  @Test
  void rejectingTwiceOrAfterPayIsRefused() {
    when(writer.markRejected(anyString(), anyString(), anyString(), any())).thenReturn(null);

    assertThatThrownBy(() -> service.reject("admin1", "w1", "again"))
        .isInstanceOf(ValidationException.class).hasMessage("This request was already decided");
    verify(ledger, never()).insert(any(BrokerLedgerRow.class));
  }

  @Test
  void aDuplicateLedgerKeyMeansSomeoneElseDecidedFirst() {
    when(ledger.insert(any(BrokerLedgerRow.class))).thenThrow(new DuplicateKeyException("dup"));

    assertThatThrownBy(() -> service.reject("admin1", "w1", "x"))
        .isInstanceOf(ValidationException.class).hasMessageContaining("already decided");
  }

  @Test
  void listFiltersByStatusAndNamesTheBroker() {
    when(withdrawals.findByStatusOrderByRequestedAtAsc(BrokerWithdrawalStatus.OPEN)).thenReturn(List.of(open));
    when(directory.find("b")).thenReturn(Optional.of(new BrokerDirectory.BrokerInfo("b",
        com.inventory.user.api.BrokerStatus.APPROVED, "Asha", null, List.of())));

    var out = service.list("OPEN");

    assertThat(out).hasSize(1);
    assertThat(out.get(0).getBrokerName()).isEqualTo("Asha");
  }

  @Test
  void revealReturnsTheRequestsOwnAccountAndAuditsWithoutTheValues() {
    open.setBankSnapshot(new BankSnapshot("Asha K", "HDFC Bank", "••••6621", "HDFC0001234"));
    open.setBankAccountCipher("CIPHER");
    when(withdrawals.findById("w1")).thenReturn(Optional.of(open));
    when(directory.decryptBankAccount("CIPHER")).thenReturn("5012345566621");

    BrokerBankRevealResponse r = service.revealBank("admin1", "w1");

    assertThat(r.getAccountNumber()).isEqualTo("5012345566621");
    assertThat(r.getHolderName()).isEqualTo("Asha K");
    assertThat(r.getBankName()).isEqualTo("HDFC Bank");
    assertThat(r.getIfsc()).isEqualTo("HDFC0001234");
    ArgumentCaptor<AuditEntry> audit = ArgumentCaptor.forClass(AuditEntry.class);
    verify(auditService).record(audit.capture());
    assertThat(audit.getValue().getAction()).isEqualTo("BROKER_WITHDRAWAL_BANK_REVEALED");
    assertThat(audit.getValue().getTargetId()).isEqualTo("w1");
    assertThat(audit.getValue().toString()).doesNotContain("5012345566621").doesNotContain("CIPHER");
  }

  @Test
  void revealOfARequestWithNoStoredAccountIsRefusedAndNotAudited() {
    when(withdrawals.findById("w1")).thenReturn(Optional.of(open));

    assertThatThrownBy(() -> service.revealBank("admin1", "w1")).isInstanceOf(ValidationException.class);
    verify(auditService, never()).record(any());
  }
}
