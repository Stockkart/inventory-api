package com.inventory.loyalty.domain.model;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** One shop's loyalty switch. A shop without a record has loyalty off. */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "loyalty_settings")
public class LoyaltySettings {

  @Id
  private String shopId;
  private boolean enabled;
  private String updatedBy;
  private Instant updatedAt;
}
