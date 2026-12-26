package com.inventory.loyalty.domain.model;

import java.time.Instant;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A customer's own account, one per verified email across all shops. It does not trust the shared
 * {@code customers} record, whose email any shop can type.
 */
@Data
@Document(collection = "loyalty_accounts")
public class LoyaltyAccount {

  @Id
  private String id;
  private String email;
  private String name;
  private String phone;
  private Instant consentAt;
  private String consentVersion;
  private Instant createdAt;
}
