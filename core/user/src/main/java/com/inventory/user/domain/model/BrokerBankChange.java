package com.inventory.user.domain.model;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A KYC change an approved broker asked for (address, qualification, Aadhaar, bank details; null = not asked).
 * It replaces the live values only when an admin approves. Aadhaar and account number only encrypted, with their
 * last four digits beside them. At most one PENDING per broker. The collection keeps its bank-change name.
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
  private String address;
  private String qualification;
  private String aadhaarCipher;
  private String aadhaarLast4;
  /** The four bank fields are all set or all null. */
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

  /** True when the change carries the bank fields; those are what a withdrawal request must not race with. */
  public boolean touchesBank() {
    return accountCipher != null;
  }
}
