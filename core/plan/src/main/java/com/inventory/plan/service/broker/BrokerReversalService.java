package com.inventory.plan.service.broker;

import com.inventory.plan.domain.model.BrokerLedgerRow;
import com.inventory.plan.domain.model.BrokerRowKind;
import com.inventory.plan.domain.repository.BrokerLedgerRepository;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * Undoes a broker sale after a lost chargeback or an exceptional refund (spec 8.7): one REVERSED row
 * (the negative amount) per SALE row, never for a forfeited or already reversed one. Idempotent: the
 * unique {@code (refRowId, step)} index turns a repeat into a skipped insert.
 */
@Slf4j
@Service
public class BrokerReversalService {

  @Autowired
  private BrokerLedgerRepository ledger;

  Clock clock = Clock.systemUTC();

  public void reverseForOrder(String orderId, String actorUserId) {
    List<BrokerLedgerRow> rows = ledger.findByOrderId(orderId);
    Map<String, List<BrokerLedgerRow>> followUps = new HashMap<>();
    rows.stream().filter(r -> r.getKind() != BrokerRowKind.SALE && r.getRefRowId() != null)
        .forEach(r -> followUps.computeIfAbsent(r.getRefRowId(), k -> new ArrayList<>()).add(r));
    for (BrokerLedgerRow sale : rows) {
      if (sale.getKind() != BrokerRowKind.SALE) {
        continue;
      }
      boolean closed = followUps.getOrDefault(sale.getId(), List.of()).stream()
          .anyMatch(f -> f.getKind() == BrokerRowKind.REVERSED || f.getKind() == BrokerRowKind.FORFEITED);
      if (closed) {
        continue;
      }
      try {
        ledger.insert(BrokerLedgerRow.builder().orderId(sale.getOrderId()).shopId(sale.getShopId())
            .brokerId(sale.getBrokerId()).part(sale.getPart()).kind(BrokerRowKind.REVERSED)
            .amount(sale.getAmount().negate()).refRowId(sale.getId()).step(BrokerLedgerRow.STEP_REVERSAL)
            .createdAt(clock.instant())
            .createdByType(actorUserId == null ? BrokerLedgerRow.ACTOR_SYSTEM : BrokerLedgerRow.ACTOR_ADMIN)
            .createdById(actorUserId).build());
      } catch (DuplicateKeyException e) {
        log.info("Broker row {} of order {} was already reversed", sale.getId(), orderId);
      }
    }
  }
}
