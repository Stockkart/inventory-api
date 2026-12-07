package com.inventory.plan.rest.dto.response;

import com.inventory.plan.service.audit.AuditTermTag;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One plan transaction of a shop on the detail page, order-linked or not. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditTermRow {
  private String planCode;
  private String planName;
  private Instant termStartsAt;
  private Instant termEndsAt;
  private BigDecimal amount;
  private Instant createdAt;
  private Instant refundedAt;
  private String paymentOrderId;
  private AuditTermTag tag;
}
