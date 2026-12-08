package com.inventory.plan.domain.model;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * The shop's agreement, at checkout, that all payments are final and non-refundable. Stored on the
 * order as proof for a payment dispute. Absent on orders created before the agreement was required.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TermsAcceptance {

  private Instant acceptedAt;
  private String userId;
  /** The terms in force when the shop agreed ({@code plan.checkout.terms-version}). */
  private String termsVersion;
  /** The address the hosting proxy saw (the last {@code X-Forwarded-For} entry). */
  private String clientIp;
}
