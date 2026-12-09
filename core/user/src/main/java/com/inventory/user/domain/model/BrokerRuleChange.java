package com.inventory.user.domain.model;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** Who changed which rule of a broker, when, from what to what (JSON). */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = BrokerRuleChange.COLLECTION)
public class BrokerRuleChange {

  public static final String COLLECTION = "broker_rule_changes";

  @Id
  private String id;
  private String brokerId;
  /** "ADMIN" or "BROKER". */
  private String actorType;
  private String actorId;
  /** poolRule, commissionRule or sellRights. */
  private String field;
  private String oldValueJson;
  private String newValueJson;
  private Instant at;
}
