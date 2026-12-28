package com.inventory.loyalty.domain.model;

import java.math.BigDecimal;
import java.time.Instant;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One line of a member's points. The id names the bill or return ({@code EARN|purchaseId},
 * {@code BACK|refundId}, {@code SPEND|purchaseId|n}, {@code GIVE|refundId|n}), so running twice
 * counts once.
 */
@Data
@Document(collection = "loyalty_points")
public class LoyaltyPointsEntry {

  public enum Type {
    EARN,
    BACK,
    SPEND,
    GIVE
  }

  @Id
  private String id;
  private String shopId;
  private String memberId;
  private String purchaseId;
  /** On SPEND and GIVE: the bill whose earned points these are. Null on EARN and BACK. */
  private String lotPurchaseId;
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
