package com.inventory.plan.service.broker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.inventory.common.exception.ValidationException;
import com.inventory.common.tx.MongoTx;
import com.inventory.plan.domain.model.BrokerLedgerRow;
import com.inventory.plan.domain.model.BrokerRowKind;
import com.inventory.plan.domain.model.BrokerWithdrawal;
import com.inventory.plan.domain.model.BrokerWithdrawalStatus;
import com.inventory.plan.domain.repository.BrokerLedgerRepository;
import com.inventory.plan.domain.repository.BrokerWithdrawalRepository;
import com.inventory.plan.mapper.BrokerWithdrawalMapper;
import com.inventory.plan.rest.dto.response.BrokerWithdrawalResponse;
import com.inventory.plan.service.broker.BrokerBalanceService.BrokerBalance;
import com.inventory.user.api.BrokerDirectory;
import com.inventory.user.api.BrokerDirectory.BankSnapshot;
import com.inventory.user.api.BrokerDirectory.BrokerInfo;
import com.inventory.user.api.BrokerStatus;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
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
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BrokerWithdrawalServiceTest {

  @Mock private BrokerDirectory directory;
  @Mock private BrokerBalanceService balanceService;
  @Mock private BrokerLedgerRepository ledger;
  @Mock private BrokerWithdrawalRepository withdrawals;
  @Mock private MongoTx mongoTx;
  @Mock private BrokerLedgerGuard guard;
  @Spy private BrokerWithdrawalMapper mapper = Mappers.getMapper(BrokerWithdrawalMapper.class);
  @InjectMocks private BrokerWithdrawalService service;
  private boolean inTx;

  @BeforeEach
  @SuppressWarnings("unchecked")
  void setUp() {
    ReflectionTestUtils.setField(service, "minimum", new BigDecimal("5000.00"));
    ReflectionTestUtils.setField(service, "tdsPercent", BigDecimal.ZERO);
    when(mongoTx.run(any(), any(), any(Supplier.class))).thenAnswer(inv -> {
      inTx = true;
      try {
        try {
          return ((Supplier<?>) inv.getArgument(2)).get();
        } catch (IllegalStateException conflict) { // like MongoTx: a write conflict runs the flow again
          return ((Supplier<?>) inv.getArgument(2)).get();
        }
      } finally {
        inTx = false;
      }
    });
    info(BrokerStatus.APPROVED, false, true, false);
    balance("5000.00");
    when(ledger.save(any(BrokerLedgerRow.class))).thenAnswer(inv -> {
      BrokerLedgerRow r = inv.getArgument(0);
      r.setId("hold1");
      return r;
    });
    when(withdrawals.insert(any(BrokerWithdrawal.class))).thenAnswer(inv -> {
      BrokerWithdrawal w = inv.getArgument(0);
      w.setId("w1");
      return w;
    });
  }

  private void info(BrokerStatus status, boolean blocked, boolean bankComplete, boolean bankChangePending) {
    when(directory.find("b")).thenReturn(Optional.of(new BrokerInfo("b", status, "B", null, List.of(), blocked,
        bankComplete, bankChangePending, bankComplete ? new BankSnapshot("Asha", "HDFC", "••••1234", "HDFC0001234") : null, "CIPHER")));
  }

  private void balance(String available) {
    when(balanceService.balance("b")).thenReturn(new BrokerBalance(new BigDecimal(available), BigDecimal.ZERO,
        BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));
  }

  private void refused(String fragment) {
    assertThatThrownBy(() -> service.apply("b")).isInstanceOf(ValidationException.class).hasMessageContaining(fragment);
    verify(ledger, never()).save(any(BrokerLedgerRow.class));
    verify(withdrawals, never()).insert(any(BrokerWithdrawal.class));
  }

  @Test
  void exactlyTheMinimumAppliesWithANegativeHoldAndABankSnapshot() {
    BrokerWithdrawalResponse r = service.apply("b");

    ArgumentCaptor<BrokerLedgerRow> hold = ArgumentCaptor.forClass(BrokerLedgerRow.class);
    verify(ledger).save(hold.capture());
    assertThat(hold.getValue().getKind()).isEqualTo(BrokerRowKind.WITHDRAWAL_HOLD);
    assertThat(hold.getValue().getAmount()).isEqualByComparingTo("-5000.00");
    assertThat(hold.getValue().getBrokerId()).isEqualTo("b");
    ArgumentCaptor<BrokerWithdrawal> req = ArgumentCaptor.forClass(BrokerWithdrawal.class);
    verify(withdrawals).insert(req.capture());
    assertThat(req.getValue().getAmount()).isEqualByComparingTo("5000.00");
    assertThat(req.getValue().getStatus()).isEqualTo(BrokerWithdrawalStatus.OPEN);
    assertThat(req.getValue().getHoldRowId()).isEqualTo("hold1");
    assertThat(req.getValue().getBankSnapshot().accountMasked()).isEqualTo("••••1234");
    assertThat(req.getValue().getTdsPercent()).isEqualByComparingTo("0");
    assertThat(req.getValue().getTdsAmount()).isEqualByComparingTo("0.00");
    assertThat(req.getValue().getNetPayable()).isEqualByComparingTo("5000.00");
    assertThat(r.getId()).isEqualTo("w1");
  }

  @Test
  void theRequestKeepsTheEncryptedFullAccountNumberButNeverReturnsIt() {
    BrokerWithdrawalResponse r = service.apply("b");

    ArgumentCaptor<BrokerWithdrawal> req = ArgumentCaptor.forClass(BrokerWithdrawal.class);
    verify(withdrawals).insert(req.capture());
    assertThat(req.getValue().getBankAccountCipher()).isEqualTo("CIPHER");
    assertThat(r.toString()).doesNotContain("CIPHER");
  }

  @Test
  void theBrokersStandingIsReadInsideTheTransactionThatWritesTheHold() {
    boolean[] readInside = {false};
    when(directory.find("b")).thenAnswer(inv -> {
      readInside[0] = inTx;
      return Optional.of(new BrokerInfo("b", BrokerStatus.APPROVED, "B", null, List.of(), false, true, false,
          new BankSnapshot("Asha", "HDFC", "••••1234", "HDFC0001234"), "CIPHER"));
    });

    service.apply("b");

    assertThat(readInside[0]).isTrue();
  }

  @Test
  void theRequestTakesTheWholeAvailableBalanceRoundedToPaise() {
    balance("7250.456");

    service.apply("b");

    ArgumentCaptor<BrokerWithdrawal> req = ArgumentCaptor.forClass(BrokerWithdrawal.class);
    verify(withdrawals).insert(req.capture());
    assertThat(req.getValue().getAmount()).isEqualByComparingTo("7250.46");
  }

  @Test
  void tdsIsComputedByTheBackendWhenConfigured() {
    ReflectionTestUtils.setField(service, "tdsPercent", new BigDecimal("2"));

    service.apply("b");

    ArgumentCaptor<BrokerWithdrawal> req = ArgumentCaptor.forClass(BrokerWithdrawal.class);
    verify(withdrawals).insert(req.capture());
    assertThat(req.getValue().getTdsAmount()).isEqualByComparingTo("100.00");
    assertThat(req.getValue().getNetPayable()).isEqualByComparingTo("4900.00");
  }

  @Test
  void belowTheMinimumIsRefused() {
    balance("4999.99");
    refused("minimum");
  }

  @Test
  void aNegativeBalanceIsRefused() {
    balance("-10.00");
    refused("minimum");
  }

  @Test
  void aBlockedBrokerIsRefused() {
    info(BrokerStatus.APPROVED, true, true, false);
    refused("blocked");
  }

  @Test
  void noKycIsRefusedWithAskToCompleteKyc() {
    info(BrokerStatus.APPROVED, false, false, false);
    refused("Complete your KYC");
  }

  @Test
  void aPendingBankChangeIsRefused() {
    info(BrokerStatus.APPROVED, false, true, true);
    refused("Bank change is awaiting approval");
  }

  @Test
  void aSuspendedBrokerCanApply() {
    info(BrokerStatus.SUSPENDED, false, true, false);

    assertThat(service.apply("b").getStatus()).isEqualTo(BrokerWithdrawalStatus.OPEN);
  }

  @Test
  void aPendingOrRejectedBrokerIsRefused() {
    info(BrokerStatus.PENDING, false, true, false);
    refused("status");
  }

  @Test
  void aSecondApplyWhileOneIsOpenIsRefused() {
    when(withdrawals.existsByBrokerIdAndStatus("b", BrokerWithdrawalStatus.OPEN)).thenReturn(true);
    refused("open withdrawal");
  }

  @Test
  void aDuplicateKeyFromTheUniqueIndexMapsToTheSameMessage() {
    when(withdrawals.insert(any(BrokerWithdrawal.class))).thenThrow(new DuplicateKeyException("dup"));

    assertThatThrownBy(() -> service.apply("b")).isInstanceOf(ValidationException.class)
        .hasMessageContaining("open withdrawal");
  }

  @Test
  void listReturnsTheBrokersRequests() {
    when(withdrawals.findByBrokerIdOrderByRequestedAtDesc("b")).thenReturn(List.of(
        BrokerWithdrawal.builder().id("w1").brokerId("b").amount(new BigDecimal("5000.00"))
            .status(BrokerWithdrawalStatus.PAID).utr("UTR123").build()));

    assertThat(service.list("b")).extracting(BrokerWithdrawalResponse::getUtr).containsExactly("UTR123");
  }

  @Test
  void theBrokerGuardIsWrittenBeforeStandingAndBalanceAreRead() {
    service.apply("b");

    InOrder order = inOrder(guard, directory, balanceService, ledger);
    order.verify(guard).lockBrokers(List.of("b"));
    order.verify(directory).find("b");
    order.verify(balanceService).balance("b");
    order.verify(ledger).save(any(BrokerLedgerRow.class));
  }

  @Test
  void aWriteConflictWithAReversalRunsTheApplyAgainAndTheRetrySeesTheLowerBalance() {
    int[] locks = {0};
    org.mockito.Mockito.doAnswer(inv -> {
      if (locks[0]++ == 0) {
        balance("1200.00"); // the reversal that won the conflict has committed by the retry
        throw new IllegalStateException("WriteConflict");
      }
      return null;
    }).when(guard).lockBrokers(List.of("b"));

    refused("minimum");
    verify(ledger, never()).save(any(BrokerLedgerRow.class));
  }
}
