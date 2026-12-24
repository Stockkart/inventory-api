package com.inventory.product.rest.dto.request;

import java.math.BigDecimal;
import lombok.Data;

/** One throw-away entry. */
@Data
public class RecordCafeWasteRequest {
  /** Made by the client once per entry (8-64 of A-Z a-z 0-9 _ -); a repeat is stored once. */
  private String requestId;
  private String productId;
  /** Whole base units; a decimal is refused, never truncated. */
  private BigDecimal quantity;
  /** ROTTEN, SPILLED, EXPIRED or OTHER. */
  private String reason;
  private String note;
}
