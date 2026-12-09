package com.inventory.user.domain.model;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** A message shown on a broker's own pages, e.g. that its selling rules changed. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = BrokerNotice.COLLECTION)
public class BrokerNotice {

  public static final String COLLECTION = "broker_notices";

  @Id
  private String id;
  private String brokerId;
  private String text;
  private Instant createdAt;
  private Instant readAt;
}
