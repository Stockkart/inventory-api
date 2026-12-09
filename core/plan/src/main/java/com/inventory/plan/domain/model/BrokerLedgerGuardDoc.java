package com.inventory.plan.domain.model;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** Only a version counter: {@code order:<orderId>} or {@code broker:<brokerId>}, bumped to make flows conflict. */
@Data
@Document(collection = "broker_ledger_guards")
public class BrokerLedgerGuardDoc {

  @Id
  private String id;
  private long version;
}
