package com.inventory.loyalty.domain.model;

import java.math.BigDecimal;
import java.time.Instant;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One line of a member's points. The id is {@code EARN|purchaseId} or {@code BACK|refundId}, so a
 * bill or return that runs twice counts once.
 */
@Data
@Document(collection = "loyalty_points")
public class LoyaltyPointsEntry {

  public enum Type {
    EARN,
    BACK
  }

  @Id
  private String id;
  private String shopId;
  private String memberId;
  private String purchaseId;
  private Type type;
  /** Negative when taken back. */
  private int points;
  /** Goods money earned on, or returned. */
  private BigDecimal amount;
  /** The earning bill's expiry, also on its take-backs; null never expires. */
  private Instant expiresAt;
  /** The minimum bill that applied when it was earned; a return below it keeps nothing. */
  private BigDecimal minimumBill;
  /** The staff user who matched the member, or made the return. */
  private String createdBy;
  private Instant createdAt;
}
