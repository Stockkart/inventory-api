package com.inventory.plan.domain.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One line of the broker ledger. Append-only: rows are inserted and never updated or deleted. A SALE
 * row carries a broker's part of one sale; every later change is a follow-up row whose {@code refRowId}
 * points at it, at most one per {@code step} (unique {@code (refRowId, step)}).
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "broker_ledger")
public class BrokerLedgerRow {

  public static final String STEP_REVIEW = "REVIEW";
  public static final String STEP_PAYOUT = "PAYOUT";
  public static final String STEP_REVERSAL = "REVERSAL";
  /** The one decision (paid or released) on a WITHDRAWAL_HOLD row. */
  public static final String STEP_WITHDRAWAL_DECISION = "WITHDRAWAL_DECISION";
  public static final String ACTOR_SYSTEM = "SYSTEM";
  public static final String ACTOR_ADMIN = "ADMIN";

  @Id
  private String id;
  private String orderId;
  private String shopId;
  private String brokerId;
  private BrokerPart part;
  private BrokerRowKind kind;
  /** Signed. SALE rows and their follow-ups carry the sale amount; REVERSED carries its negative. */
  private BigDecimal amount;
  /** The SALE row a follow-up points at; null on SALE rows. */
  private String refRowId;
  /** STEP_REVIEW, STEP_PAYOUT or STEP_REVERSAL on follow-ups; null on SALE rows. */
  private String step;
  /** SALE rows only. */
  private BrokerRowState state;
  /** What the split was computed from; on the first row of a sale only. */
  private Map<String, Object> snapshot;
  /** Reason or note an admin gave, on follow-ups. */
  private String note;
  private Instant createdAt;
  private String createdByType;
  private String createdById;
}
