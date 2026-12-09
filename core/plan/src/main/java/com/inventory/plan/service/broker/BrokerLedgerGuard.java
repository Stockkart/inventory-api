package com.inventory.plan.service.broker;

import com.inventory.plan.domain.model.BrokerLedgerGuardDoc;
import java.util.Collection;
import java.util.TreeSet;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

/**
 * Makes concurrent ledger flows collide. MongoDB aborts a transaction only when two of them write the
 * same document, and the flows here each insert different append-only ledger rows, so on their own they
 * never conflict. Every flow that decides from an order's rows (reversal, review, training release or
 * forfeit) first {@link #lockOrder bumps the order's guard document}; every flow that decides from a
 * broker's balance (withdrawal, and the reversal that lowers it) {@link #lockBrokers bumps the broker's}.
 * Call these as the first writes inside the MongoTx callback and read the rows afterwards: the loser gets
 * a write conflict, MongoTx runs it again, and the second read sees the winner's rows.
 */
@Component
public class BrokerLedgerGuard {

  @Autowired
  private MongoTemplate mongoTemplate;

  public void lockOrder(String orderId) {
    bump("order:" + orderId);
  }

  /** Sorted and de-duplicated, so two flows locking the same brokers always take them in the same order. */
  public void lockBrokers(Collection<String> brokerIds) {
    new TreeSet<>(brokerIds).forEach(id -> bump("broker:" + id));
  }

  private void bump(String key) {
    mongoTemplate.upsert(new Query(Criteria.where("_id").is(key)), new Update().inc("version", 1), BrokerLedgerGuardDoc.class);
  }
}
