package com.inventory.loyalty.domain.model;

import java.time.Instant;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** One customer account in one shop's loyalty program. Phone and email are unique within the shop. */
@Data
@Document(collection = "loyalty_memberships")
public class LoyaltyMembership {

  @Id
  private String id;
  private String shopId;
  private String accountId;
  private String name;
  private String phone;
  private String email;
  private String joinedBy;
  private Instant joinedAt;
  /** Wrong emails typed for this member since {@code emailFailuresSince}. */
  private int emailFailures;
  private Instant emailFailuresSince;
}
