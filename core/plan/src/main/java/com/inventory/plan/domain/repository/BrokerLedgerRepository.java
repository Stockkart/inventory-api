package com.inventory.plan.domain.repository;

import com.inventory.plan.domain.model.BrokerLedgerRow;
import com.inventory.plan.domain.model.BrokerPart;
import com.inventory.plan.domain.model.BrokerRowKind;
import com.inventory.plan.domain.model.BrokerRowState;
import java.util.Collection;
import java.util.List;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

/** Insert-only in practice: nothing in the code base updates or deletes a ledger row. */
@Repository
public interface BrokerLedgerRepository extends MongoRepository<BrokerLedgerRow, String> {

  /** Every row a broker holds, SALE rows and follow-ups, in one query. */
  List<BrokerLedgerRow> findByBrokerId(String brokerId);

  List<BrokerLedgerRow> findByOrderId(String orderId);

  List<BrokerLedgerRow> findByRefRowIdIn(Collection<String> refRowIds);

  List<BrokerLedgerRow> findByKindAndState(BrokerRowKind kind, BrokerRowState state);

  List<BrokerLedgerRow> findByKindAndPart(BrokerRowKind kind, BrokerPart part);
}
