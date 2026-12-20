package com.inventory.product.rest.dto.response;

import java.time.Instant;
import lombok.Data;

@Data
public class CafeTableResponse {
  private String id;
  private String name;
  private boolean active;
  private int sortOrder;
  /** What the printed QR carries; the screen builds the public link from it. */
  private String qrToken;
  private Instant createdAt;
  private Instant updatedAt;
}
