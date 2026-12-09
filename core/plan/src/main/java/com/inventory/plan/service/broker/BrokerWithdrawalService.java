package com.inventory.plan.service.broker;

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
import com.inventory.user.api.BrokerDirectory;
import com.inventory.user.api.BrokerDirectory.BrokerInfo;
import com.inventory.user.api.BrokerStatus;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * A broker applies to withdraw its whole available balance (spec 8.8). One transaction writes the
 * WITHDRAWAL_HOLD ledger row (negative, so the amount is no longer available) and the request. The
 * unique partial index on open requests is the guard when two applies race: the loser's transaction
 * rolls back, hold row included.
 */
@Service
public class BrokerWithdrawalService {

  static final String ALREADY_OPEN = "You already have an open withdrawal request";

  @Autowired
  private BrokerDirectory brokerDirectory;
  @Autowired
  private BrokerBalanceService balanceService;
  @Autowired
  private BrokerLedgerRepository ledger;
  @Autowired
  private BrokerWithdrawalRepository withdrawals;
  @Autowired
  private MongoTx mongoTx;
  @Autowired
  private BrokerLedgerGuard guard;
  @Autowired
  private BrokerWithdrawalMapper mapper;

  @Value("${broker.withdrawal.minimum:5000.00}")
  private BigDecimal minimum;
  /** TDS 194H is an open business item (spec 11): recorded, default zero, not enabled. */
  @Value("${broker.withdrawal.tds-percent:0}")
  private BigDecimal tdsPercent;

  Clock clock = Clock.systemUTC();

  public BrokerWithdrawalResponse apply(String brokerId) {
    try {
      return mongoTx.run(MongoTx.BROKER_WITHDRAWAL, brokerId, () -> createRequest(brokerId));
    } catch (DuplicateKeyException e) {
      throw new ValidationException(ALREADY_OPEN);
    }
  }

  public List<BrokerWithdrawalResponse> list(String brokerId) {
    return withdrawals.findByBrokerIdOrderByRequestedAtDesc(brokerId).stream().map(mapper::toResponse).toList();
  }

  /**
   * Every state check runs inside the transaction that writes the hold: the broker's standing and bank,
   * an open request, and the available balance are read here, not before, and only after the broker's guard
   * document was written: a reversal that lowers the balance writes the same guard, so one of the two
   * gets a write conflict and runs again on the other's rows.
   */
  private BrokerWithdrawalResponse createRequest(String brokerId) {
    guard.lockBrokers(List.of(brokerId));
    BrokerInfo broker = brokerDirectory.find(brokerId).orElseThrow(() -> new ValidationException("Broker not found"));
    if (broker.status() != BrokerStatus.APPROVED && broker.status() != BrokerStatus.SUSPENDED) {
      throw new ValidationException("Withdrawals are not available in your current status");
    }
    if (broker.withdrawalsBlocked()) {
      throw new ValidationException("Withdrawals are blocked on your account. Contact support.");
    }
    if (!broker.bankComplete()) {
      throw new ValidationException("Add your bank details before withdrawing");
    }
    if (broker.bankChangePending()) {
      throw new ValidationException("Bank change is awaiting approval");
    }
    if (withdrawals.existsByBrokerIdAndStatus(brokerId, BrokerWithdrawalStatus.OPEN)) {
      throw new ValidationException(ALREADY_OPEN);
    }
    BigDecimal amount = balanceService.balance(broker.id()).available().setScale(2, RoundingMode.HALF_UP);
    if (amount.compareTo(minimum) < 0) {
      throw new ValidationException("The minimum to withdraw is Rs " + minimum.setScale(2, RoundingMode.HALF_UP)
          + " of available balance");
    }
    BrokerLedgerRow hold = ledger.save(BrokerLedgerRow.builder().brokerId(broker.id())
        .kind(BrokerRowKind.WITHDRAWAL_HOLD).amount(amount.negate()).createdAt(clock.instant())
        .createdByType(BrokerLedgerRow.ACTOR_SYSTEM).build());
    BigDecimal tds = amount.multiply(tdsPercent).divide(new BigDecimal("100"), 2, RoundingMode.HALF_UP);
    BrokerWithdrawal saved = withdrawals.insert(BrokerWithdrawal.builder().brokerId(broker.id()).amount(amount)
        .status(BrokerWithdrawalStatus.OPEN).holdRowId(hold.getId()).bankSnapshot(broker.bank())
        .bankAccountCipher(broker.bankAccountCipher())
        .tdsPercent(tdsPercent).tdsAmount(tds).netPayable(amount.subtract(tds)).requestedAt(clock.instant()).build());
    return mapper.toResponse(saved);
  }
}
