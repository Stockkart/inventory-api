package com.inventory.user.domain.model;

import com.inventory.user.api.CommissionRule;
import com.inventory.user.api.PoolRule;
import com.inventory.user.api.SellRight;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One document per broker: the pool rule (top-level brokers), the commission rule (all others) and
 * the plans it may sell. A broker without a document sells nothing.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = BrokerRules.COLLECTION)
public class BrokerRules {

  public static final String COLLECTION = "broker_rules";

  @Id
  private String id;
  /** Unique (owner index script). */
  private String brokerId;
  private PoolRule poolRule;
  private CommissionRule commissionRule;
  @Builder.Default
  private List<SellRight> sellRights = new ArrayList<>();
  private Instant updatedAt;
  private String updatedByType;
  private String updatedById;
}
