package com.inventory.plan.domain.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Records plan payment transactions when a shop subscribes to a plan.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "plan_transactions")
public class PlanTransaction {

  @Id
  private String id;
  private String shopId;
  private String planId;
  private String planName;
  /** Amount paid (e.g. arcPrice or price). */
  private BigDecimal amount;
  /** Duration in months (1 = monthly). */
  private Integer durationMonths;
  /** Payment method: CARD, UPI, NET_BANKING, etc. */
  private String paymentMethod;
  private Instant createdAt;
  private String paymentOrderId;
  private String provider;
  private String providerPaymentId;
  private String providerOrderId;
  /** Catalogue code of the plan bought; null for legacy plans. */
  private String planCode;
  /** Pricing snapshot copied from the order. */
  private List<OrderLine> items;
  private BigDecimal subtotal;
  private BigDecimal discountTotal;
  private BigDecimal walletCredit;
  /** Upgrade mid-term: unused value of the replaced plan taken off {@code amount}; null otherwise. */
  private BigDecimal upgradeCredit;
  private Instant termStartsAt;
  private Instant termEndsAt;
  /** Set when the order was refunded and this term taken back. */
  private Instant refundedAt;
}
