package com.inventory.product.rest.dto.response;

import java.time.Instant;
import lombok.Data;

@Data
public class CafeTableResponse {
  private String id;
  private String name;
  private boolean active;
  private int sortOrder;
  private String qrToken;
  /** The full guest link the printed QR carries. */
  private String orderUrl;
  private Instant createdAt;
  private Instant updatedAt;
}
