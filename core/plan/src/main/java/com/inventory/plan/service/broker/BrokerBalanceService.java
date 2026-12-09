package com.inventory.plan.service.broker;

import com.inventory.plan.domain.model.BrokerLedgerRow;
import com.inventory.plan.domain.model.BrokerPart;
import com.inventory.plan.domain.model.BrokerRowKind;
import com.inventory.plan.domain.model.BrokerRowState;
import com.inventory.plan.domain.model.BrokerRowStatus;
import com.inventory.plan.domain.repository.BrokerLedgerRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Balances and earnings, read from the append-only ledger: one query by broker, grouped in memory. A
 * SALE row's status comes from its follow-up rows (see {@link #statusOf}); nothing is stored per balance.
 */
@Service
public class BrokerBalanceService {

  private static final BigDecimal ZERO = new BigDecimal("0.00");

  @Autowired
  private BrokerLedgerRepository ledger;

  /**
   * available: payable now. heldTraining: waiting for training sign-off. heldReview: waiting for admin
   * review of a self-sale. reversedTotal: the (negative) sum of reversals. A reversal cancels its sale
   * row, so it nets to zero in the buckets; one whose sale row is not in this ledger comes off
   * {@code available}, which may go negative (money already paid out; spec 8.7). withdrawalPending: held by
   * open withdrawal requests (already out of available). withdrawnTotal: paid out. debt: what a negative
   * available owes back, else zero.
   */
  public record BrokerBalance(BigDecimal available, BigDecimal heldTraining, BigDecimal heldReview,
      BigDecimal reversedTotal, BigDecimal withdrawalPending, BigDecimal withdrawnTotal, BigDecimal debt) {}

  public record EarningRow(String rowId, String orderId, String shopId, BrokerPart part, BigDecimal amount,
      BrokerRowStatus status, Instant createdAt) {}

  public BrokerBalance balance(String brokerId) {
    List<BrokerLedgerRow> rows = ledger.findByBrokerId(brokerId);
    Map<String, List<BrokerLedgerRow>> followUps = followUpsByRow(rows);
    BigDecimal available = ZERO;
    BigDecimal heldTraining = ZERO;
    BigDecimal heldReview = ZERO;
    BigDecimal reversed = ZERO;
    for (BrokerLedgerRow row : rows) {
      if (row.getKind() == BrokerRowKind.SALE) {
        switch (statusOf(row, followUps.getOrDefault(row.getId(), List.of()))) {
          case AVAILABLE -> available = available.add(row.getAmount());
          case HELD_TRAINING -> heldTraining = heldTraining.add(row.getAmount());
          case HELD_REVIEW -> heldReview = heldReview.add(row.getAmount());
          case FORFEITED -> { }
          case REVERSED -> reversed = reversed.subtract(row.getAmount());
        }
      }
    }
    Map<String, BrokerLedgerRow> saleById = new HashMap<>();
    rows.stream().filter(r -> r.getKind() == BrokerRowKind.SALE).forEach(r -> saleById.put(r.getId(), r));
    for (BrokerLedgerRow row : rows) {
      if (row.getKind() == BrokerRowKind.REVERSED && !saleById.containsKey(row.getRefRowId())) {
        available = available.add(row.getAmount());
        reversed = reversed.add(row.getAmount());
      }
    }
    BigDecimal pending = ZERO;
    BigDecimal withdrawn = ZERO;
    for (BrokerLedgerRow row : rows) {
      if (row.getKind() != BrokerRowKind.WITHDRAWAL_HOLD) {
        continue;
      }
      available = available.add(row.getAmount());
      List<BrokerLedgerRow> decided = followUps.getOrDefault(row.getId(), List.of());
      if (has(decided, BrokerRowKind.WITHDRAWAL_RELEASED)) {
        available = available.subtract(row.getAmount());
      } else if (has(decided, BrokerRowKind.WITHDRAWAL_PAID)) {
        withdrawn = withdrawn.subtract(row.getAmount());
      } else {
        pending = pending.subtract(row.getAmount());
      }
    }
    BigDecimal debt = available.signum() < 0 ? available.negate() : ZERO;
    return new BrokerBalance(available, heldTraining, heldReview, reversed, pending, withdrawn, debt);
  }

  /** One row per SALE row, newest first. */
  public List<EarningRow> earnings(String brokerId, int page, int size) {
    List<BrokerLedgerRow> rows = ledger.findByBrokerId(brokerId);
    Map<String, List<BrokerLedgerRow>> followUps = followUpsByRow(rows);
    return rows.stream()
        .filter(r -> r.getKind() == BrokerRowKind.SALE)
        .sorted(Comparator.comparing(BrokerLedgerRow::getCreatedAt, Comparator.nullsFirst(Comparator.naturalOrder()))
            .reversed())
        .skip((long) Math.max(page, 0) * size)
        .limit(size)
        .map(r -> new EarningRow(r.getId(), r.getOrderId(), r.getShopId(), r.getPart(), r.getAmount(),
            statusOf(r, followUps.getOrDefault(r.getId(), List.of())), r.getCreatedAt()))
        .toList();
  }

  /**
   * A SALE row's status from its follow-ups. Reversed and forfeited are final. A reviewed self-sale is
   * payable, except its training part, which still waits for sign-off (spec 8.5).
   */
  public static BrokerRowStatus statusOf(BrokerLedgerRow sale, Collection<BrokerLedgerRow> followUps) {
    boolean reversed = has(followUps, BrokerRowKind.REVERSED);
    boolean forfeited = has(followUps, BrokerRowKind.FORFEITED);
    boolean approved = has(followUps, BrokerRowKind.REVIEW_APPROVED);
    boolean released = has(followUps, BrokerRowKind.TRAINING_RELEASED);
    if (reversed) {
      return BrokerRowStatus.REVERSED;
    }
    if (forfeited) {
      return BrokerRowStatus.FORFEITED;
    }
    BrokerRowState state = sale.getState();
    if (state == BrokerRowState.HELD_REVIEW && !approved) {
      return BrokerRowStatus.HELD_REVIEW;
    }
    boolean training = state == BrokerRowState.HELD_TRAINING
        || (state == BrokerRowState.HELD_REVIEW && sale.getPart() == BrokerPart.TRAINING);
    return training && !released ? BrokerRowStatus.HELD_TRAINING : BrokerRowStatus.AVAILABLE;
  }

  private static boolean has(Collection<BrokerLedgerRow> followUps, BrokerRowKind kind) {
    return followUps.stream().anyMatch(f -> f.getKind() == kind);
  }

  private static Map<String, List<BrokerLedgerRow>> followUpsByRow(List<BrokerLedgerRow> rows) {
    Map<String, List<BrokerLedgerRow>> byRow = new HashMap<>();
    rows.stream().filter(r -> r.getKind() != BrokerRowKind.SALE && r.getRefRowId() != null)
        .forEach(r -> byRow.computeIfAbsent(r.getRefRowId(), k -> new ArrayList<>()).add(r));
    return byRow;
  }
}
