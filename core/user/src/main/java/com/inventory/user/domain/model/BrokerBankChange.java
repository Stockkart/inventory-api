package com.inventory.user.domain.model;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * New bank details an approved broker asked for. They replace the live ones only when an admin approves.
 * Account number only encrypted, with its last four digits beside it. At most one PENDING per broker.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = BrokerBankChange.COLLECTION)
public class BrokerBankChange {

  public static final String COLLECTION = "broker_bank_changes";
  public static final String PENDING = "PENDING";
  public static final String APPROVED = "APPROVED";
  public static final String REJECTED = "REJECTED";

  @Id
  private String id;
  private String brokerId;
  private String holderName;
  private String bankName;
  private String accountCipher;
  private String accountLast4;
  private String ifsc;
  /** PENDING, APPROVED or REJECTED. */
  private String status;
  private String rejectReason;
  private Instant requestedAt;
  private Instant decidedAt;
  private String decidedByAdminId;
}
