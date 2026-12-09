package com.inventory.user.domain.model;

import com.inventory.user.api.BrokerStatus;
import java.time.Instant;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A member of the broker network. Separate from shop users and admins: its own sessions in
 * {@link BrokerSession}. Aadhaar and bank account number are only stored encrypted, with their last
 * four digits beside them for display.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = BrokerUser.COLLECTION)
public class BrokerUser {

  public static final String COLLECTION = "broker_users";

  @Id
  private String id;
  /** Trimmed and lower-cased; unique. */
  private String email;
  private String name;
  private String phone;
  /** Null until the invite is accepted. */
  private String passwordHash;
  private BrokerStatus status;
  private String statusReason;
  private String parentBrokerId;
  /** Top of the tree first, direct parent last; empty for top-level brokers. */
  private List<String> ancestorIds;
  /** "ADMIN" or "BROKER". */
  private String invitedByType;
  private String invitedById;
  /** SHA-256 of the one-time invite token; null once used. */
  private String inviteTokenHash;
  private Instant inviteExpiresAt;
  private String address;
  private String qualification;
  private String aadhaarCipher;
  private String aadhaarLast4;
  private String bankHolderName;
  private String bankName;
  private String bankAccountCipher;
  private String bankAccountLast4;
  private String ifsc;
  private Instant kycSubmittedAt;
  private Instant approvedAt;
  private String approvedByAdminId;
  /** Set only by admin; payouts stop while true. */
  private boolean withdrawalsBlocked;
  private String withdrawalsBlockedReason;
  private int failedLoginCount;
  private Instant lockedUntil;
  private String resetTokenHash;
  private Instant resetTokenExpiresAt;
  private Instant createdAt;
  private Instant updatedAt;
  private Instant lastLoginAt;

  public boolean isLockedAt(Instant now) {
    return lockedUntil != null && lockedUntil.isAfter(now);
  }
}
